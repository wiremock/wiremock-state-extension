package org.wiremock.extensions.state.store;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.wiremock.extensions.state.RedisStore;
import org.wiremock.extensions.state.internal.ContextManager;
import org.wiremock.extensions.state.internal.TransactionManager;
import org.wiremock.extensions.state.internal.model.Context;
import redis.clients.jedis.JedisPooled;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class RedisStoreTest {

    private static GenericContainer<?> redis;
    private static JedisPooled jedis;
    private RedisStore store;

    @BeforeAll
    static void start() {
        redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
        redis.start();
        jedis = new JedisPooled(redis.getHost(), redis.getMappedPort(6379));
    }

    @AfterAll
    static void stop() {
        if (jedis != null) jedis.close();
        if (redis != null) redis.stop();
    }

    @BeforeEach
    void setUp() {
        store = new RedisStore(jedis, 0);
        store.clear();
    }

    @Test
    void putGetRemove() {
        var context = new Context("ctx");
        context.getProperties().put("a", "b");
        context.incUpdateCount();
        store.put("context:ctx", context);

        var loaded = (Context) store.get("context:ctx").orElseThrow();
        assertThat(loaded.getProperties()).containsEntry("a", "b");
        assertThat(loaded.getUpdateCount()).isEqualTo(1L);
        assertThat(store.getAllKeys()).containsExactly("context:ctx");

        store.remove("context:ctx");
        assertThat(store.get("context:ctx")).isEmpty();
    }

    @Test
    void clearRemovesAllKeys() {
        store.put("a", new Context("a"));
        store.put("b", new Context("b"));
        store.clear();
        assertThat(store.getAllKeys()).isEmpty();
    }

    @Test
    void defaultPrefixIsUsed() {
        store.put("k", new Context("k"));
        assertThat(jedis.exists("wiremock-state:k")).isTrue();
    }

    @Test
    void configuredPrefixIsUsed() {
        new RedisStore(jedis, 0, "instanceA").put("k", new Context("k"));
        assertThat(jedis.exists("wiremock-state:instanceA:k")).isTrue();
    }

    @Test
    void instancesAreSeparatedAndClearOnlyAffectsOwnPrefix() {
        var a = new RedisStore(jedis, 0, "a");
        var b = new RedisStore(jedis, 0, "b");
        var ab = new RedisStore(jedis, 0, "ab");
        a.put("k", new Context("k"));
        b.put("k", new Context("k"));
        ab.put("k", new Context("k"));
        jedis.set("other:x", "1");

        assertThat(a.getAllKeys()).containsExactly("k");
        b.remove("k");
        assertThat(a.get("k")).isPresent();
        b.put("k", new Context("k"));

        a.clear();

        assertThat(a.getAllKeys()).isEmpty();
        assertThat(b.get("k")).isPresent();
        assertThat(ab.get("k")).isPresent();
        assertThat(jedis.exists("other:x")).isTrue();
        jedis.del("other:x");
    }

    @Test
    void clearViaContextManagerKeepsOtherPrefix() {
        var a = new RedisStore(jedis, 0, "a");
        var b = new RedisStore(jedis, 0, "b");
        var contextManagerA = new ContextManager(a, new TransactionManager(a));
        contextManagerA.createOrUpdateContextState("req", "ctx", java.util.Map.of("k", "v"));
        b.put("keep", new Context("keep"));
        assertThat(a.getAllKeys()).anyMatch(it -> it.startsWith("transaction:"));

        contextManagerA.clearStore();

        assertThat(a.getAllKeys()).isEmpty();
        assertThat(b.get("keep")).isPresent();
    }
}
