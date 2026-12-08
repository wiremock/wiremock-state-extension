package org.wiremock.extensions.state;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.wiremock.extensions.state.internal.model.Context;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.params.ClientKillParams;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class StoreFactoryRedisTest {

    private static GenericContainer<?> redis;

    @BeforeAll
    static void start() {
        redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
        redis.start();
    }

    @AfterAll
    static void stop() {
        if (redis != null) redis.stop();
    }

    @Test
    void replacesConnectionClosedByRedisBeforeReadingState() throws Exception {
        var host = redis.getHost();
        var port = redis.getMappedPort(6379);
        try (var admin = new Jedis(host, port)) {
            var existingClients = clientIds(admin);
            var properties = Map.of(
                "wiremock.state.extension.store.type", "REDIS",
                "wiremock.state.extension.redis.url", "redis://" + host + ":" + port);
            var store = (RedisStore) StoreFactory.create(properties::get, key -> null);
            try (var jedis = StoreFactoryTest.jedisOf(store)) {
                var context = new Context("idle");
                context.getProperties().put("key", "value");
                store.put("idle", context);

                var storeClients = clientIds(admin);
                storeClients.removeAll(existingClients);
                assertThat(storeClients).hasSize(1);
                var closedClientId = storeClients.iterator().next();
                assertThat(admin.clientKill(ClientKillParams.clientKillParams().id(closedClientId))).isEqualTo(1);

                var loaded = (Context) store.get("idle").orElseThrow();
                assertThat(loaded.getProperties()).containsEntry("key", "value");
                assertThat(clientIds(admin)).doesNotContain(closedClientId);
            }
        }
    }

    private static Set<String> clientIds(Jedis admin) {
        return Arrays.stream(admin.clientList().split("\n"))
            .map(line -> line.split(" ", 2)[0].substring("id=".length()))
            .collect(Collectors.toSet());
    }
}
