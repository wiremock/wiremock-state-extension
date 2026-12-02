package org.wiremock.extensions.state;


import org.junit.jupiter.api.Test;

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
}
