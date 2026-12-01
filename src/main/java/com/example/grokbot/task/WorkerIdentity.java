package com.example.grokbot.task;

import com.example.grokbot.common.util.Ids;
import org.springframework.stereotype.Component;

/**
 * Identity of this runtime instance. It is written as {@code leaseOwner} on claimed tasks and is
 * the fencing token of every lease renewal; a renewal only succeeds for the owning instance.
 */
@Component
public final class WorkerIdentity {

    private final String workerId;

    public WorkerIdentity() {
        this(buildWorkerId());
    }

    WorkerIdentity(String workerId) {
        this.workerId = workerId;
    }

    public String workerId() {
        return workerId;
    }

    @Override
    public String toString() {
        return workerId;
    }

    private static String buildWorkerId() {
        String host;
        try {
            host = java.net.InetAddress.getLocalHost().getHostName();
        } catch (RuntimeException | java.net.UnknownHostException ignored) {
            host = System.getenv().getOrDefault("HOSTNAME", "localhost");
        }
        String safeHost = host.replaceAll("[^A-Za-z0-9_.-]", "-");
        return "worker_" + safeHost + "_" + Ids.newId("n").substring(2);
    }
}
