package com.socialapp.common.event;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Brokers run with auto.create.topics.enable=false and only create the topics listed in
 * infra/no-docker/config/kafka/topics.txt, so every topic the services use must be listed there.
 */
class KafkaTopicsProvisioningTest {

    private static final Path TOPICS_FILE = Path.of("../../infra/no-docker/config/kafka/topics.txt");

    @Test
    void everyApplicationTopicIsProvisioned() throws Exception {
        Set<String> provisioned = Files.readAllLines(TOPICS_FILE).stream()
                .map(String::trim)
                .filter(line -> !line.isEmpty())
                .collect(Collectors.toSet());

        List<String> declared = new ArrayList<>();
        for (Field field : KafkaTopics.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class) {
                declared.add((String) field.get(null));
            }
        }

        assertThat(declared).isNotEmpty();
        assertThat(provisioned).containsAll(declared);
    }
}
