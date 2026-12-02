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
import redis.clients.jedis.JedisPooled;
import redis.clients.jedis.params.ScanParams;
import redis.clients.jedis.params.SetParams;
import redis.clients.jedis.resps.ScanResult;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static com.github.tomakehurst.wiremock.common.LocalNotifier.notifier;

/**
 * Redis based {@link Store}, allowing multiple WireMock instances to share their state.
 * <p>
 * Values are Java-serialized; only types of this extension and basic JDK collections can be deserialized.
 */
public class RedisStore implements Store<String, Object> {

    static final String DEFAULT_KEY_PREFIX = "wiremock-state:";
    private static final int DEFAULT_EXPIRATION_SECONDS = 60 * 60;
    private static final ObjectInputFilter FILTER = ObjectInputFilter.Config.createFilter(
        "org.wiremock.extensions.state.internal.model.*;java.util.*;java.lang.*;!*"
    );

    private final JedisPooled jedis;
    private final long expirationSeconds;
    private final String keyPrefix;

    public RedisStore(JedisPooled jedis, int expirationSeconds) {
        this(jedis, expirationSeconds, null);
    }

    /**
     * @param instancePrefix optional name separating this store from others in the same Redis; keys are stored as
     *                       {@code wiremock-state:<instancePrefix>:<key>}. Must not contain Redis glob characters or ':'.
     */
    public RedisStore(JedisPooled jedis, int expirationSeconds, String instancePrefix) {
        this.jedis = jedis;
        this.keyPrefix = instancePrefix == null || instancePrefix.isBlank()
            ? DEFAULT_KEY_PREFIX
            : DEFAULT_KEY_PREFIX + validatePrefix(instancePrefix.trim()) + ":";
        this.expirationSeconds = expirationSeconds > 0 ? expirationSeconds : DEFAULT_EXPIRATION_SECONDS;
    }

    @Override
    public Stream<String> getAllKeys() {
        return scanKeys().stream().map(it -> it.substring(keyPrefix.length()));
    }

    @Override
    public Optional<Object> get(String key) {
        var data = jedis.get(redisKey(key).getBytes(StandardCharsets.UTF_8));
        return Optional.ofNullable(data).map(RedisStore::deserialize);
    }

    @Override
    public void put(String key, Object content) {
        jedis.set(redisKey(key).getBytes(StandardCharsets.UTF_8), serialize(content), SetParams.setParams().ex(expirationSeconds));
    }

    @Override
    public void remove(String key) {
        jedis.del(redisKey(key));
    }

    @Override
    public void clear() {
        notifier().info(String.format("Clearing Redis cache for key prefix '%s'", keyPrefix));
        var keys = scanKeys();
        if (!keys.isEmpty()) {
            jedis.del(keys.toArray(new String[0]));
        }
    }

    private List<String> scanKeys() {
        var keys = new ArrayList<String>();
        var params = new ScanParams().match(keyPrefix + "*").count(500);
        var cursor = ScanParams.SCAN_POINTER_START;
        do {
            ScanResult<String> result = jedis.scan(cursor, params);
            keys.addAll(result.getResult());
            cursor = result.getCursor();
        } while (!ScanParams.SCAN_POINTER_START.equals(cursor));
        return keys;
    }

    private String redisKey(String key) {
        return keyPrefix + key;
    }

    private static String validatePrefix(String prefix) {
        if (!prefix.matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException("Redis key prefix may only contain the characters [A-Za-z0-9._-]");
        }
        return prefix;
    }

    private static byte[] serialize(Object value) {
        var bytes = new ByteArrayOutputStream();
        try (var out = new ObjectOutputStream(bytes)) {
            out.writeObject(value);
        } catch (IOException e) {
            throw new IllegalStateException("Unable to serialize state for Redis", e);
        }
        return bytes.toByteArray();
    }

    private static Object deserialize(byte[] data) {
        try (var in = new ObjectInputStream(new ByteArrayInputStream(data))) {
            in.setObjectInputFilter(FILTER);
            return in.readObject();
        } catch (IOException | ClassNotFoundException e) {
            throw new IllegalStateException("Unable to deserialize state from Redis", e);
        }
    }
}
