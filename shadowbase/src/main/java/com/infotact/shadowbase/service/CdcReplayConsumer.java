package com.infotact.shadowbase.service;

import com.infotact.shadowbase.dto.CdcRowEvent;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Kafka Consumer listening to Debezium CDC events on mockserver.sample_shop.customers.
 * Deserializes row events, generates dynamic replay SQL, executes it against the
 * active shadow container via JDBC, and pushes live telemetry over SSE.
 */
@Service
@Slf4j
public class CdcReplayConsumer {

    private static final int MAX_RECENT_EVENTS = 50;
    public static final String CUSTOMERS_TOPIC = "mockserver.sample_shop.customers";

    private final CdcEventDeserializer deserializer;
    private final DynamicSqlGeneratorService sqlGenerator;
    private final ReplayStreamService replayStreamService;
    private final ShadowReplayExecutorService shadowReplayExecutor;
    private final AtomicLong totalConsumedEvents = new AtomicLong(0);
    private final Deque<CdcRowEvent> recentRowEvents = new ConcurrentLinkedDeque<>();

    @Autowired
    public CdcReplayConsumer(
            CdcEventDeserializer deserializer,
            DynamicSqlGeneratorService sqlGenerator,
            ReplayStreamService replayStreamService,
            ShadowReplayExecutorService shadowReplayExecutor) {
        this.deserializer = deserializer;
        this.sqlGenerator = sqlGenerator;
        this.replayStreamService = replayStreamService;
        this.shadowReplayExecutor = shadowReplayExecutor;
    }

    @KafkaListener(
            topics = CUSTOMERS_TOPIC,
            groupId = "${spring.kafka.consumer.group-id:shadowbase-replay-group}",
            containerFactory = "kafkaListenerContainerFactory"
    )
    public void consumeCustomerEvent(ConsumerRecord<String, String> record) {
        if (record == null) {
            return;
        }

        Optional<CdcRowEvent> parsedOpt = deserializer.deserialize(
                record.value(),
                record.topic(),
                record.partition(),
                record.offset(),
                record.timestamp()
        );

        if (parsedOpt.isEmpty()) {
            log.debug("Skipped empty or non-deserializable CDC record on topic [{}] offset [{}]",
                    record.topic(), record.offset());
            return;
        }

        CdcRowEvent rowEvent = parsedOpt.get();
        long count = totalConsumedEvents.incrementAndGet();
        recentRowEvents.addFirst(rowEvent);
        while (recentRowEvents.size() > MAX_RECENT_EVENTS) {
            recentRowEvents.pollLast();
        }

        Optional<String> generatedSqlOpt = sqlGenerator.generateSql(rowEvent);
        String generatedSql = generatedSqlOpt.orElse("");

        ShadowReplayExecutorService.ReplayStatus replayStatus = shadowReplayExecutor != null
                ? shadowReplayExecutor.replay(rowEvent, generatedSql)
                : ShadowReplayExecutorService.ReplayStatus.SKIPPED;

        log.info("CDC Consumer [#{}]: Topic [{}], Table [{}], Op [{}], Replay [{}], SQL [{}]",
                count, rowEvent.getTopic(), rowEvent.getTable(), rowEvent.getOperation(), replayStatus, generatedSql);

        Map<String, Object> ssePayload = new LinkedHashMap<>();
        ssePayload.put("sequence", count);
        ssePayload.put("topic", rowEvent.getTopic());
        ssePayload.put("table", rowEvent.getTable());
        ssePayload.put("op", rowEvent.getOperation());
        ssePayload.put("offset", rowEvent.getOffset());
        ssePayload.put("generatedSql", generatedSql);
        ssePayload.put("replayStatus", replayStatus.name());
        ssePayload.put("timestamp", System.currentTimeMillis());

        replayStreamService.broadcastEvent("cdc-sql", ssePayload);
    }

    public long getTotalConsumedEvents() {
        return totalConsumedEvents.get();
    }

    public List<CdcRowEvent> getRecentRowEvents() {
        return new ArrayList<>(recentRowEvents);
    }

    /**
     * Day 24: Returns a map of lowercase table names -> column names actively seen
     * in recent Kafka CDC traffic so SqlAnalysisService can flag breaking DDL drops.
     */
    public Map<String, Set<String>> getActiveTrafficColumnsByTable() {
        Map<String, Set<String>> activeColumns = new HashMap<>();
        for (CdcRowEvent ev : recentRowEvents) {
            if (ev.getTable() == null || ev.getTable().isBlank()) {
                continue;
            }
            String tableKey = ev.getTable().toLowerCase(Locale.ROOT);
            Set<String> cols = activeColumns.computeIfAbsent(tableKey, k -> new LinkedHashSet<>());
            if (ev.getAfterFields() != null) {
                ev.getAfterFields().keySet().forEach(c -> cols.add(c.toLowerCase(Locale.ROOT)));
            }
            if (ev.getBeforeFields() != null) {
                ev.getBeforeFields().keySet().forEach(c -> cols.add(c.toLowerCase(Locale.ROOT)));
            }
        }
        return Collections.unmodifiableMap(activeColumns);
    }

    public long countRecentEventsForTable(String tableName) {
        if (tableName == null || tableName.isBlank()) {
            return 0L;
        }
        String target = tableName.toLowerCase(Locale.ROOT);
        return recentRowEvents.stream()
                .filter(ev -> ev.getTable() != null && ev.getTable().equalsIgnoreCase(target))
                .count();
    }

    public List<Map<String, Object>> getRecentEvents() {
        List<Map<String, Object>> mapped = new ArrayList<>();
        for (CdcRowEvent ev : recentRowEvents) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("topic", ev.getTopic());
            entry.put("partition", ev.getPartition());
            entry.put("offset", ev.getOffset());
            entry.put("ts_ms", ev.getTimestampMs());
            entry.put("op", ev.getOperation());
            entry.put("table", ev.getTable());
            entry.put("before", ev.getBeforeFields());
            entry.put("after", ev.getAfterFields());
            sqlGenerator.generateSql(ev).ifPresent(sql -> entry.put("generatedSql", sql));
            mapped.add(entry);
        }
        return mapped;
    }

    public void resetStats() {
        totalConsumedEvents.set(0);
        recentRowEvents.clear();
    }
}
