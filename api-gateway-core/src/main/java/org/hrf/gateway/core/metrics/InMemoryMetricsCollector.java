package org.hrf.gateway.core.metrics;

import org.hrf.gateway.model.AccessRecord;
import org.hrf.gateway.model.MetricsSnapshot;
import org.hrf.gateway.model.RequestOutcome;
import org.hrf.gateway.spi.MetricsCollector;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Asynchronous in-memory metrics collector. Request threads only do a
 * non-blocking {@code offer} into a bounded ring buffer (dropping on
 * pressure); a background daemon drains batches and aggregates per-second
 * buckets for QPS, latency percentiles, outcome categories and recent logs.
 */
public class InMemoryMetricsCollector implements MetricsCollector {

    private static final int MAX_WINDOW_SECONDS = 300;
    private static final int MAX_LATENCIES_PER_BUCKET = 4096;
    private static final int MAX_LOGS = 1000;
    private static final int MAX_API_LATENCIES = 1024;

    private final BlockingQueue<AccessRecord> queue;
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicLong dropped = new AtomicLong();
    private final Object lock = new Object();
    private final TreeMap<Long, SecondBucket> buckets = new TreeMap<Long, SecondBucket>();
    private final Deque<AccessRecord> recentLogs = new ArrayDeque<AccessRecord>();
    private final Thread drainer;
    private volatile boolean running = true;

    public InMemoryMetricsCollector() {
        this(8192);
    }

    public InMemoryMetricsCollector(int queueCapacity) {
        this.queue = new ArrayBlockingQueue<AccessRecord>(Math.max(16, queueCapacity));
        this.drainer = new Thread(new Runnable() {
            @Override
            public void run() {
                drainLoop();
            }
        }, "gateway-metrics-drainer");
        this.drainer.setDaemon(true);
        this.drainer.start();
    }

    @Override
    public void requestStarted() {
        inFlight.incrementAndGet();
    }

    @Override
    public void requestCompleted(AccessRecord record) {
        int current = inFlight.get();
        while (current > 0 && !inFlight.compareAndSet(current, current - 1)) {
            current = inFlight.get();
        }
        if (record == null) {
            return;
        }
        if (record.getTimestamp() <= 0L) {
            record.setTimestamp(System.currentTimeMillis());
        }
        if (!queue.offer(record)) {
            dropped.incrementAndGet();
        }
    }

    private void drainLoop() {
        List<AccessRecord> batch = new ArrayList<AccessRecord>(512);
        while (running) {
            try {
                AccessRecord first = queue.poll(200L, TimeUnit.MILLISECONDS);
                if (first == null) {
                    continue;
                }
                batch.clear();
                batch.add(first);
                queue.drainTo(batch, 511);
                processBatch(batch);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Throwable ignored) {
                // keep the drainer alive
            }
        }
    }

    /** Drains queued records synchronously; mainly for tests and shutdown. */
    public void flush() {
        List<AccessRecord> batch = new ArrayList<AccessRecord>();
        queue.drainTo(batch);
        if (!batch.isEmpty()) {
            processBatch(batch);
        }
    }

    private void processBatch(List<AccessRecord> batch) {
        long nowSec = System.currentTimeMillis() / 1000L;
        synchronized (lock) {
            for (AccessRecord record : batch) {
                long sec = record.getTimestamp() / 1000L;
                SecondBucket bucket = buckets.get(sec);
                if (bucket == null) {
                    bucket = new SecondBucket();
                    buckets.put(sec, bucket);
                }
                bucket.add(record);
                recentLogs.addLast(record);
                while (recentLogs.size() > MAX_LOGS) {
                    recentLogs.removeFirst();
                }
            }
            long cutoff = nowSec - MAX_WINDOW_SECONDS - 1L;
            while (!buckets.isEmpty() && buckets.firstKey() < cutoff) {
                buckets.pollFirstEntry();
            }
        }
    }

    @Override
    public MetricsSnapshot snapshot(int windowSeconds) {
        int window = Math.max(1, Math.min(MAX_WINDOW_SECONDS, windowSeconds));
        flush();
        long nowSec = System.currentTimeMillis() / 1000L;
        long fromSec = nowSec - window + 1L;
        synchronized (lock) {
            List<Long> latencies = new ArrayList<Long>();
            long total = 0L;
            long success = 0L;
            Map<RequestOutcome, Long> outcomeCounts = new EnumMap<RequestOutcome, Long>(RequestOutcome.class);
            Map<String, ApiAccumulator> apiAccumulators = new LinkedHashMap<String, ApiAccumulator>();

            for (Map.Entry<Long, SecondBucket> entry : buckets.tailMap(fromSec, true).entrySet()) {
                SecondBucket bucket = entry.getValue();
                total += bucket.count;
                success += bucket.successCount;
                latencies.addAll(bucket.latencies);
                for (Map.Entry<RequestOutcome, Long> oe : bucket.outcomes.entrySet()) {
                    Long old = outcomeCounts.get(oe.getKey());
                    outcomeCounts.put(oe.getKey(), (old == null ? 0L : old) + oe.getValue());
                }
                for (Map.Entry<String, ApiAccumulator> ae : bucket.apis.entrySet()) {
                    ApiAccumulator acc = apiAccumulators.get(ae.getKey());
                    if (acc == null) {
                        acc = new ApiAccumulator(ae.getKey());
                        apiAccumulators.put(ae.getKey(), acc);
                    }
                    acc.merge(ae.getValue());
                }
            }

            MetricsSnapshot snapshot = new MetricsSnapshot();
            snapshot.setCollectedAt(System.currentTimeMillis());
            snapshot.setWindowSeconds(window);
            snapshot.setTotalRequests(total);
            snapshot.setQps(total / (double) window);
            snapshot.setSuccessRate(total == 0L ? 0.0 : (double) success / (double) total);
            snapshot.setErrorRate(total == 0L ? 0.0 : (double) (total - success) / (double) total);
            snapshot.setInFlight(inFlight.get());
            snapshot.setDroppedRecords(dropped.get());
            snapshot.setP50Ms(percentile(latencies, 0.50));
            snapshot.setP95Ms(percentile(latencies, 0.95));
            snapshot.setP99Ms(percentile(latencies, 0.99));
            Map<String, Long> outcomes = new LinkedHashMap<String, Long>();
            for (Map.Entry<RequestOutcome, Long> e : outcomeCounts.entrySet()) {
                outcomes.put(e.getKey().name(), e.getValue());
            }
            snapshot.setOutcomeCounts(outcomes);

            List<MetricsSnapshot.TimeSeriesPoint> series = new ArrayList<MetricsSnapshot.TimeSeriesPoint>();
            for (long sec = fromSec; sec <= nowSec; sec++) {
                SecondBucket bucket = buckets.get(sec);
                MetricsSnapshot.TimeSeriesPoint point = new MetricsSnapshot.TimeSeriesPoint();
                point.setTimestamp(sec * 1000L);
                if (bucket != null) {
                    point.setCount(bucket.count);
                    point.setSuccessCount(bucket.successCount);
                    point.setErrorCount(bucket.count - bucket.successCount);
                    point.setAvgMs(bucket.count == 0L ? 0.0 : (double) bucket.elapsedSum / bucket.count);
                    point.setP95Ms(percentile(bucket.latencies, 0.95));
                }
                series.add(point);
            }
            snapshot.setSeries(series);

            List<MetricsSnapshot.ApiMetric> apiMetrics = new ArrayList<MetricsSnapshot.ApiMetric>();
            for (ApiAccumulator acc : apiAccumulators.values()) {
                MetricsSnapshot.ApiMetric metric = new MetricsSnapshot.ApiMetric();
                metric.setApiName(acc.apiName);
                metric.setCount(acc.count);
                metric.setErrorCount(acc.errorCount);
                metric.setSuccessRate(acc.count == 0L ? 0.0 : (double) (acc.count - acc.errorCount) / acc.count);
                metric.setP95Ms(percentile(acc.latencies, 0.95));
                apiMetrics.add(metric);
            }
            Collections.sort(apiMetrics, new java.util.Comparator<MetricsSnapshot.ApiMetric>() {
                @Override
                public int compare(MetricsSnapshot.ApiMetric a, MetricsSnapshot.ApiMetric b) {
                    return Long.compare(b.getCount(), a.getCount());
                }
            });
            snapshot.setApis(apiMetrics);
            return snapshot;
        }
    }

    @Override
    public List<AccessRecord> recentLogs(int limit) {
        flush();
        int max = Math.max(1, Math.min(MAX_LOGS, limit));
        synchronized (lock) {
            List<AccessRecord> result = new ArrayList<AccessRecord>(Math.min(max, recentLogs.size()));
            java.util.Iterator<AccessRecord> it = recentLogs.descendingIterator();
            while (it.hasNext() && result.size() < max) {
                result.add(it.next());
            }
            return result;
        }
    }

    @Override
    public void stop() {
        running = false;
        drainer.interrupt();
        try {
            drainer.join(1000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        flush();
    }

    private static long percentile(List<Long> values, double p) {
        if (values == null || values.isEmpty()) {
            return 0L;
        }
        List<Long> copy = new ArrayList<Long>(values);
        Collections.sort(copy);
        int index = (int) Math.ceil(p * copy.size()) - 1;
        if (index < 0) {
            index = 0;
        }
        if (index >= copy.size()) {
            index = copy.size() - 1;
        }
        return copy.get(index);
    }

    private static final class SecondBucket {
        private long count;
        private long successCount;
        private long elapsedSum;
        private final List<Long> latencies = new ArrayList<Long>();
        private final Map<RequestOutcome, Long> outcomes = new EnumMap<RequestOutcome, Long>(RequestOutcome.class);
        private final Map<String, ApiAccumulator> apis = new LinkedHashMap<String, ApiAccumulator>();

        private void add(AccessRecord record) {
            count++;
            boolean ok = record.getOutcome() == RequestOutcome.SUCCESS;
            if (ok) {
                successCount++;
            }
            elapsedSum += Math.max(0L, record.getElapsedMs());
            if (latencies.size() < MAX_LATENCIES_PER_BUCKET) {
                latencies.add(Math.max(0L, record.getElapsedMs()));
            }
            RequestOutcome outcome = record.getOutcome() == null ? RequestOutcome.SYSTEM_ERROR : record.getOutcome();
            Long old = outcomes.get(outcome);
            outcomes.put(outcome, (old == null ? 0L : old) + 1L);
            String apiName = record.getApiName() == null ? "(unknown)" : record.getApiName();
            ApiAccumulator acc = apis.get(apiName);
            if (acc == null) {
                acc = new ApiAccumulator(apiName);
                apis.put(apiName, acc);
            }
            acc.add(record);
        }
    }

    private static final class ApiAccumulator {
        private final String apiName;
        private long count;
        private long errorCount;
        private final List<Long> latencies = new ArrayList<Long>();

        private ApiAccumulator(String apiName) {
            this.apiName = apiName;
        }

        private void add(AccessRecord record) {
            count++;
            if (record.getOutcome() != RequestOutcome.SUCCESS) {
                errorCount++;
            }
            if (latencies.size() < MAX_API_LATENCIES) {
                latencies.add(Math.max(0L, record.getElapsedMs()));
            }
        }

        private void merge(ApiAccumulator other) {
            count += other.count;
            errorCount += other.errorCount;
            int space = MAX_API_LATENCIES - latencies.size();
            if (space > 0) {
                latencies.addAll(other.latencies.subList(0, Math.min(space, other.latencies.size())));
            }
        }
    }
}
