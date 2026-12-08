package org.wiremock.extensions.state;


import org.apache.commons.pool2.impl.GenericObjectPoolConfig;
import org.junit.jupiter.api.Test;
import redis.clients.jedis.Connection;
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.exceptions.JedisException;

import java.net.ServerSocket;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StoreFactoryTest {

    private static java.util.function.Function<String, String> map(Map<String, String> m) {
        return m::get;
    }

    @Test
    void defaultsToCaffeine() {
        assertThat(StoreFactory.create(map(Map.of()), map(Map.of()))).isInstanceOf(CaffeineStore.class);
    }

    @Test
    void selectsRedisFromEnvironment() {
        var store = StoreFactory.create(map(Map.of()), map(Map.of(
            "WIREMOCK_STATE_EXTENSION_STORE_TYPE", "REDIS",
            "WIREMOCK_STATE_EXTENSION_REDIS_URL", "redis://user:secret@localhost:6379/0")));
        assertThat(store).isInstanceOf(RedisStore.class);
    }

    @Test
    void factoryEnablesValidationOnBorrow() throws Exception {
        var store = (RedisStore) StoreFactory.create(map(Map.of(
            "wiremock.state.extension.store.type", "REDIS",
            "wiremock.state.extension.redis.url", URL)), map(Map.of()));
        try (var jedis = jedisOf(store)) {
            assertThat(jedis.getPool().getTestOnBorrow()).isTrue();
            assertThat(jedis.getPool().getMaxTotal()).isEqualTo(8);
        }
    }

    @Test
    void redisStoreDoesNotChangeSuppliedPoolConfiguration() {
        var config = new GenericObjectPoolConfig<Connection>();
        config.setTestOnBorrow(false);
        config.setMaxTotal(3);
        try (var jedis = new JedisPooled(config, java.net.URI.create(URL))) {
            new RedisStore(jedis, 0);
            assertThat(jedis.getPool().getTestOnBorrow()).isFalse();
            assertThat(jedis.getPool().getMaxTotal()).isEqualTo(3);
        }
    }

    @Test
    void unavailableRedisReportsAnError() throws Exception {
        int port;
        try (var socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        var store = (RedisStore) StoreFactory.create(map(Map.of(
            "wiremock.state.extension.store.type", "REDIS",
            "wiremock.state.extension.redis.url", "redis://127.0.0.1:" + port)), map(Map.of()));
        try (var jedis = jedisOf(store)) {
            assertThatThrownBy(() -> store.get("missing")).isInstanceOf(JedisException.class);
        }
    }

    static JedisPooled jedisOf(RedisStore store) throws ReflectiveOperationException {
        var field = RedisStore.class.getDeclaredField("jedis");
        field.setAccessible(true);
        return (JedisPooled) field.get(store);
    }

    @Test
    void systemPropertyWinsOverEnvironment() {
        var store = StoreFactory.create(
            map(Map.of("wiremock.state.extension.store.type", "caffeine")),
            map(Map.of("WIREMOCK_STATE_EXTENSION_STORE_TYPE", "REDIS")));
        assertThat(store).isInstanceOf(CaffeineStore.class);
    }

    @Test
    void unknownTypeFails() {
        assertThatThrownBy(() -> StoreFactory.create(map(Map.of("wiremock.state.extension.store.type", "foo")), map(Map.of())))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("foo");
    }

    @Test
    void redisWithoutUrlFails() {
        assertThatThrownBy(() -> StoreFactory.create(map(Map.of("wiremock.state.extension.store.type", "REDIS")), map(Map.of())))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("redis.url");
    }

    @Test
    void invalidRedisUrlFailsWithoutLeakingCredentials() {
        assertThatThrownBy(() -> StoreFactory.create(map(Map.of(
            "wiremock.state.extension.store.type", "REDIS",
            "wiremock.state.extension.redis.url", "http://user:secret@host")), map(Map.of())))
            .isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("secret");
    }

    private static final String URL = "redis://localhost:6379/0";

    @Test
    void keyPrefixFromEnvironmentIsAccepted() {
        var store = StoreFactory.create(map(Map.of()), map(Map.of(
            "WIREMOCK_STATE_EXTENSION_STORE_TYPE", "REDIS",
            "WIREMOCK_STATE_EXTENSION_REDIS_URL", URL,
            "WIREMOCK_STATE_EXTENSION_REDIS_KEY_PREFIX", "instanceA")));
        assertThat(store).isInstanceOf(RedisStore.class);
    }

    @Test
    void invalidEnvironmentKeyPrefixIsNotIgnored() {
        assertThatThrownBy(() -> StoreFactory.create(map(Map.of()), map(Map.of(
            "WIREMOCK_STATE_EXTENSION_STORE_TYPE", "REDIS",
            "WIREMOCK_STATE_EXTENSION_REDIS_URL", URL,
            "WIREMOCK_STATE_EXTENSION_REDIS_KEY_PREFIX", "a:b"))))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("redis.key-prefix");
    }

    @Test
    void systemPropertyKeyPrefixWinsOverEnvironment() {
        assertThatThrownBy(() -> StoreFactory.create(
            map(Map.of("wiremock.state.extension.store.type", "REDIS",
                "wiremock.state.extension.redis.url", URL,
                "wiremock.state.extension.redis.key-prefix", "bad*")),
            map(Map.of("WIREMOCK_STATE_EXTENSION_REDIS_KEY_PREFIX", "good"))))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void blankKeyPrefixIsTreatedAsUnset() {
        var store = StoreFactory.create(map(Map.of(
            "wiremock.state.extension.store.type", "REDIS",
            "wiremock.state.extension.redis.url", URL,
            "wiremock.state.extension.redis.key-prefix", "  ")), map(Map.of()));
        assertThat(store).isInstanceOf(RedisStore.class);
    }

    @Test
    void invalidKeyPrefixesFail() {
        for (var bad : new String[]{"a*", "a:b", "a?", "a[b]", "a\\b"}) {
            assertThatThrownBy(() -> StoreFactory.create(map(Map.of(
                "wiremock.state.extension.store.type", "REDIS",
                "wiremock.state.extension.redis.url", URL,
                "wiremock.state.extension.redis.key-prefix", bad)), map(Map.of())))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("redis.key-prefix");
        }
    }
}
