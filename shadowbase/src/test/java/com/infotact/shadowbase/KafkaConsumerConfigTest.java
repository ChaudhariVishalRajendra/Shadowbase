package com.infotact.shadowbase;

import com.infotact.shadowbase.config.KafkaConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "shadowbase.kafka.replay.auto-startup=false")
class KafkaConsumerConfigTest {

    @Autowired
    private KafkaConsumerConfig kafkaConsumerConfig;

    @Autowired
    private ConsumerFactory<String, String> cdcConsumerFactory;

    @Autowired
    private ConcurrentKafkaListenerContainerFactory<String, String> kafkaListenerContainerFactory;

    @Test
    @DisplayName("Verify Kafka ConsumerFactory configures bootstrap servers, group ID, and deserializers")
    void testConsumerFactoryConfiguration() {
        assertNotNull(kafkaConsumerConfig, "KafkaConsumerConfig bean should be loaded");
        assertNotNull(cdcConsumerFactory, "ConsumerFactory bean should be created");

        Map<String, Object> props = cdcConsumerFactory.getConfigurationProperties();
        assertEquals("localhost:9092", props.get(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG));
        assertEquals("shadowbase-replay-group", props.get(ConsumerConfig.GROUP_ID_CONFIG));
        assertEquals("earliest", props.get(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG));
        assertEquals(StringDeserializer.class, props.get(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG));
        assertEquals(StringDeserializer.class, props.get(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG));
    }

    @Test
    @DisplayName("Verify ConcurrentKafkaListenerContainerFactory is fault-tolerant on missing topics")
    void testListenerContainerFactory() {
        assertNotNull(kafkaListenerContainerFactory, "KafkaListenerContainerFactory should be created");
        assertFalse(kafkaListenerContainerFactory.getContainerProperties().isMissingTopicsFatal(),
                "Missing topics should not be fatal on startup");
    }
}
