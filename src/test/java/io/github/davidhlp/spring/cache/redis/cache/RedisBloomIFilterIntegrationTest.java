package io.github.davidhlp.spring.cache.redis.cache;




import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Arrays;
import java.util.Collections;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * RedisBloomIFilter 集成测试 — 真实 Redis 验证。
 *
 * <p>Use real hashes and server errors, with mocks for malformed replies and connection failures.
 */
@DisplayName("RedisBloomIFilter Tests (real Redis)")
class RedisBloomIFilterIntegrationTest extends AbstractRedisIntegrationTest {

    @Autowired
    @Qualifier("redisCacheTemplate")
    private RedisTemplate<String, Object> redisTemplate;

    private BloomFilterConfig config;
    private RedisBloomIFilter filter;

    @BeforeEach
    void setUp() {
        redisTemplate.getConnectionFactory().getConnection().flushDb();

        config = new BloomFilterConfig("bf:", 1024, 3, 100);
        filter = new RedisBloomIFilter(redisTemplate, config, null);
        filter.init();
    }

    @Nested
    @DisplayName("add")
    class AddTests {

        @Test
        @DisplayName("adds key to real Redis bloom filter")
        void add_validKey_isVisibleToRealRedis() {
            filter.add("test-cache", "test-key");

            assertThat(filter.mightContain("test-cache", "test-key")).isTrue();
        }

        @Test
        void separatorsInCacheNameAndKeyDoNotAliasPositions() {
            filter.add("a::b", "c");
            filter.add("a", "b::c");

            assertThat(redisTemplate.opsForHash().keys("bf:a"))
                    .containsExactlyInAnyOrderElementsOf(Arrays.stream(config.positionsFor("b::c"))
                            .mapToObj(String::valueOf).toList());
        }

        @Test
        void reusesPositionsAcrossCachesWithoutSharingMembership() {
            BloomFilterConfig trackedConfig = spy(config);
            RedisBloomIFilter trackedFilter = new RedisBloomIFilter(redisTemplate, trackedConfig, null);
            trackedFilter.init();

            trackedFilter.add("first", "key");
            assertThat(trackedFilter.mightContain("second", "key")).isFalse();
            trackedFilter.add("second", "key");
            assertThat(trackedFilter.mightContain("second", "key")).isTrue();
            verify(trackedConfig).positionsFor("key");
        }

        @Test
        @DisplayName("handles null cacheName gracefully")
        void add_nullCacheName_doesNotThrow() {
            filter.add(null, "key");

            assertThat(filter.mightContain(null, "key")).isFalse();
        }

        @Test
        @DisplayName("handles null key gracefully")
        void add_nullKey_doesNotThrow() {
            filter.add("cache", null);

            assertThat(filter.mightContain("cache", null)).isFalse();
        }

        @Test
        void defaultTemplateReadsRawMarkersAndRepeatedPositionsWithoutFailures() {
            assertThat(redisTemplate.getValueSerializer()).isInstanceOf(SecureJacksonRedisSerializer.class);
            SimpleMeterRegistry registry = new SimpleMeterRegistry();
            RedisBloomIFilter repeated = new RedisBloomIFilter(
                    redisTemplate, new BloomFilterConfig("bf:", 1, 3, 100), registry);
            repeated.init();

            repeated.add("test-cache", "key");
            repeated.add("test-cache", "key");
            byte[] marker = redisTemplate.execute((RedisCallback<byte[]>) connection ->
                    connection.hashCommands().hGet("bf:test-cache".getBytes(), "0".getBytes()));
            assertThat(marker).containsExactly((byte) '1');
            assertThat(repeated.mightContain("test-cache", "key")).isTrue();
            assertThat(registry.get("bloomsift.add.failures").counter().count()).isZero();
            assertThat(registry.get("bloomsift.check.failures").counter().count()).isZero();
        }
    }

    @Nested
    @DisplayName("mightContain")
    class MightContainTests {

        @Test
        @DisplayName("returns true when all real hash positions exist")
        void mightContain_allPositionsExist_returnsTrue() {
            filter.add("test-cache", "test-key");

            assertThat(filter.mightContain("test-cache", "test-key")).isTrue();
        }

        @Test
        @DisplayName("returns false when a real hash position is missing")
        void mightContain_anyPositionMissing_returnsFalse() {
            filter.add("test-cache", "test-key");
            int missingPosition = config.positionsFor("test-key")[1];
            redisTemplate.opsForHash().delete("bf:test-cache", String.valueOf(missingPosition));

            assertThat(filter.mightContain("test-cache", "test-key")).isFalse();
        }

        @Test
        @DisplayName("handles null cacheName gracefully")
        void mightContain_nullCacheName_returnsFalse() {
            assertThat(filter.mightContain(null, "key")).isFalse();
        }

        @Test
        @DisplayName("handles null key gracefully")
        void mightContain_nullKey_returnsFalse() {
            assertThat(filter.mightContain("cache", null)).isFalse();
        }

        @Test
        @DisplayName("returns true on Redis exception to avoid false negatives")
        void mightContain_exception_returnsTrue() {
            // fault injection — real Redis cannot throw on demand
            RedisTemplate<String, String> throwingTemplate = mock(RedisTemplate.class);
            when(throwingTemplate.executePipelined(any(RedisCallback.class), any(RedisSerializer.class)))
                    .thenThrow(new RuntimeException("Redis error"));
            RedisBloomIFilter faultFilter =
                    new RedisBloomIFilter(throwingTemplate, config, null);
            faultFilter.init();

            assertThat(faultFilter.mightContain("test-cache", "test-key")).isTrue();
        }

        @Test
        @DisplayName("returns false when all real positions are absent")
        void mightContain_allPositionsNull_returnsFalse() {
            assertThat(redisTemplate.hasKey("bf:test-cache")).isFalse();

            assertThat(filter.mightContain("test-cache", "test-key")).isFalse();
        }
    }

    @Nested
    @DisplayName("clear")
    class ClearTests {

        @Test
        @DisplayName("deletes bloom filter key from real Redis")
        void clear_existingCache_deletesKey() {
            filter.add("test-cache", "test-key");
            assertThat(redisTemplate.hasKey("bf:test-cache")).isTrue();

            filter.clear("test-cache");

            assertThat(redisTemplate.hasKey("bf:test-cache")).isFalse();
            assertThat(filter.mightContain("test-cache", "test-key")).isFalse();
        }

        @Test
        @DisplayName("handles null cacheName gracefully")
        void clear_nullCacheName_doesNotThrow() {
            filter.clear(null);

            assertThat(redisTemplate.hasKey("bf:null")).isFalse();
        }

        @Test
        @DisplayName("handles Redis delete exception gracefully")
        void clear_exception_doesNotThrow() {
            // fault injection — real Redis cannot throw on demand
            RedisTemplate<String, String> throwingTemplate = mock(RedisTemplate.class);
            when(throwingTemplate.delete(anyString()))
                    .thenThrow(new RuntimeException("Redis error"));
            RedisBloomIFilter faultFilter =
                    new RedisBloomIFilter(throwingTemplate, config, null);
            faultFilter.init();

            faultFilter.clear("test-cache");
        }
    }

    @Nested
    @DisplayName("metrics seam")
    class MetricsSeamTests {

        @Test
        @DisplayName("关闭 seam — 两个 failure counter 都不注册(字段保持 null)")
        void disabledSeam_registersNoFailureCounters() {
            RedisBloomIFilter seamFilter =
                    new RedisBloomIFilter(redisTemplate, config, DisabledMetricsRegistry.INSTANCE);
            seamFilter.init();
            assertThat(DisabledMetricsRegistry.INSTANCE.getMeters()).isEmpty();

        }

        @Test
        @DisplayName("启用 registry — 两个 failure counter 注册")
        void enabledRegistry_registersFailureCounters() {
            SimpleMeterRegistry registry = new SimpleMeterRegistry();
            RedisBloomIFilter meteredFilter = new RedisBloomIFilter(redisTemplate, config, registry);
            meteredFilter.init();

            assertThat(registry.getMeters()).hasSize(2);
        }
    }

    @Nested
    @DisplayName("False Positive Scenario")
    class FalsePositiveTests {

        @Test
        @DisplayName("real Redis bloom filter stays within the false-positive bound")
        void mightContain_manyAddedKeys_staysWithinFalsePositiveRate() {
            String cacheName = "test-cache";
            int itemCount = 100;
            int checkCount = 500;

            for (int i = 0; i < itemCount; i++) {
                filter.add(cacheName, "key-" + i);
            }

            int falsePositives = 0;
            for (int i = itemCount; i < itemCount + checkCount; i++) {
                if (filter.mightContain(cacheName, "key-" + i)) {
                    falsePositives++;
                }
            }

            double falsePositiveRate = (double) falsePositives / checkCount;
            assertThat(falsePositiveRate).isLessThan(0.15);
            assertThat(filter.mightContain(cacheName, "key-0")).isTrue();
        }
    }

    @Nested
    @DisplayName("False Negative Prevention")
    class FalseNegativePreventionTests {

        @Test
        void wrongTypeFailsOpenAndCountsBothServerErrors() {
            redisTemplate.opsForValue().set("bf:cache", "not a hash");
            SimpleMeterRegistry registry = new SimpleMeterRegistry();
            RedisBloomIFilter metered = new RedisBloomIFilter(redisTemplate, config, registry);
            metered.init();

            metered.add("cache", "key");
            assertThat(metered.mightContain("cache", "key")).isTrue();
            assertThat(registry.get("bloomsift.add.failures").counter().count()).isEqualTo(1);
            assertThat(registry.get("bloomsift.check.failures").counter().count()).isEqualTo(1);
        }

        @Test
        @SuppressWarnings("unchecked")
        void malformedRepliesFailOpenAndCountOncePerOperation() {
            RedisTemplate<String, Object> template = mock(RedisTemplate.class);
            when(template.execute(any(RedisCallback.class))).thenReturn(null);
            when(template.executePipelined(any(RedisCallback.class), eq(RedisSerializer.byteArray())))
                    .thenReturn(null, Collections.nCopies(2, null), Collections.nCopies(4, null),
                            Arrays.asList(null, new IllegalStateException(), null));
            SimpleMeterRegistry registry = new SimpleMeterRegistry();
            RedisBloomIFilter faulty = new RedisBloomIFilter(template, config, registry);
            faulty.init();

            faulty.add("cache", "key");
            for (int i = 0; i < 4; i++) {
                assertThat(faulty.mightContain("cache", "key")).isTrue();
            }
            assertThat(registry.get("bloomsift.add.failures").counter().count()).isEqualTo(1);
            assertThat(registry.get("bloomsift.check.failures").counter().count()).isEqualTo(4);
            verify(template, times(4)).executePipelined(any(RedisCallback.class), eq(RedisSerializer.byteArray()));
        }
    }
}
