package com.bcb.pmb.security;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Login rate limit: 8 failures from one IP within 5 minutes locks that window. */
public class LoginGuard {

    private static final int MAX_FAIL = 8;
    private static final long WINDOW_MS = 5 * 60 * 1000L;
    private final Map<String, Deque<Long>> fails = new ConcurrentHashMap<>();

    public boolean blocked(String ip) {
        Deque<Long> q = fails.get(ip);
        if (q == null) {
            return false;
        }
        synchronized (q) {
            long now = System.currentTimeMillis();
            while (!q.isEmpty() && now - q.peekFirst() > WINDOW_MS) {
                q.pollFirst();
            }
            return q.size() >= MAX_FAIL;
        }
    }

    public void fail(String ip) {
        long now = System.currentTimeMillis();
        // Spoofed or rotating client addresses must not grow this map without bound
        if (fails.size() > 20000) {
            fails.entrySet().removeIf(e -> {
                Deque<Long> q = e.getValue();
                synchronized (q) {
                    while (!q.isEmpty() && now - q.peekFirst() > WINDOW_MS) {
                        q.pollFirst();
                    }
                    return q.isEmpty();
                }
            });
        }
        Deque<Long> q = fails.computeIfAbsent(ip, k -> new ArrayDeque<>());
        synchronized (q) {
            q.addLast(now);
        }
    }

    public void ok(String ip) {
        fails.remove(ip);
    }
}
