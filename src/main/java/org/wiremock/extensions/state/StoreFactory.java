/*
 * Copyright (C) 2023 Dirk Bolte
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.wiremock.extensions.state;

import com.github.tomakehurst.wiremock.store.Store;
import org.apache.commons.pool2.impl.GenericObjectPoolConfig;
import redis.clients.jedis.Connection;
import redis.clients.jedis.JedisPooled;

import java.net.URI;
import java.util.function.Function;

import static com.github.tomakehurst.wiremock.common.LocalNotifier.notifier;

/**
 * Creates the {@link Store} for the standalone extension.
 * <p>
 * Each setting is read from a JVM system property first, then from an environment variable:
 * <ul>
 *   <li>{@code wiremock.state.extension.store.type} / {@code WIREMOCK_STATE_EXTENSION_STORE_TYPE}: CAFFEINE (default) or REDIS</li>
 *   <li>{@code wiremock.state.extension.redis.url} / {@code WIREMOCK_STATE_EXTENSION_REDIS_URL}: e.g. redis://user:pass@host:6379/0</li>
 *   <li>{@code wiremock.state.extension.redis.key-prefix} / {@code WIREMOCK_STATE_EXTENSION_REDIS_KEY_PREFIX}: optional, separates instances sharing one Redis</li>
 *   <li>{@code wiremock.state.extension.context.expiration.sec} / {@code WIREMOCK_STATE_EXTENSION_CONTEXT_EXPIRATION_SEC}</li>
 * </ul>
 */
public class StoreFactory {

    static final String STORE_TYPE = "wiremock.state.extension.store.type";
    static final String REDIS_URL = "wiremock.state.extension.redis.url";
    static final String REDIS_KEY_PREFIX = "wiremock.state.extension.redis.key-prefix";
    static final String EXPIRATION = "wiremock.state.extension.context.expiration.sec";

    private StoreFactory() {
    }

    public static Store<String, Object> create() {
        return create(System::getProperty, System::getenv);
    }

    static Store<String, Object> create(Function<String, String> properties, Function<String, String> env) {
        var type = read(STORE_TYPE, properties, env );
        var expiration = getExpiration(read(EXPIRATION, properties, env));
        if (type == null || type.isBlank() || type.trim().equalsIgnoreCase("CAFFEINE")) {
            return new CaffeineStore(expiration);
        }
        if (type.trim().equalsIgnoreCase("REDIS")) {
            return createRedisStore(read(REDIS_URL, properties, env), read(REDIS_KEY_PREFIX, properties, env), expiration);
        }
        throw new IllegalArgumentException(
            String.format("Unknown value '%s' for %s. Supported: CAFFEINE, REDIS", type, STORE_TYPE));
    }

    private static Store<String, Object> createRedisStore(String url, String keyPrefix, int expiration) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException(String.format("%s must be set when using the REDIS store", REDIS_URL));
        }
        URI uri;
        try {
            uri = URI.create(url.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(String.format("%s is not a valid URL", REDIS_URL));
        }
        if (uri.getHost() == null || !("redis".equals(uri.getScheme()) || "rediss".equals(uri.getScheme()))) {
            throw new IllegalArgumentException(
                String.format("%s must be of the form redis://[user:password@]host:port[/db] or rediss://...", REDIS_URL));
        }
        var prefix = keyPrefix == null || keyPrefix.isBlank() ? null : keyPrefix.trim();
        if (prefix != null && !prefix.matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException(
                String.format("%s may only contain the characters [A-Za-z0-9._-]", REDIS_KEY_PREFIX));
        }
        notifier().info(String.format("Using RedisStore with host=%s, port=%d, keyPrefix=%s, expirationSeconds=%d",
            uri.getHost(), uri.getPort(), prefix == null ? "(none)" : prefix, expiration));
        var poolConfig = new GenericObjectPoolConfig<Connection>();
        poolConfig.setTestOnBorrow(true);
        return new RedisStore(new JedisPooled(poolConfig, uri), expiration, prefix);
    }

    private static String read(String property, Function<String, String> properties, Function<String, String> env) {
        var value = properties.apply(property);
        if (value != null && !value.isBlank()) {
            return value;
        }
        return env.apply(property.toUpperCase().replace('.', '_').replace('-', '_'));
    }

    private static int getExpiration(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException | NullPointerException e) {
            return 0;
        }
    }
}
