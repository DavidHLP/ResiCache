package io.github.davidhlp.spring.cache.redis.cache;





import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.Collections;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.core.RedisTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * RedisProCacheManager 单元测试
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("RedisProCacheManager Tests")
class RedisProCacheManagerTest {

    @Mock
    private RedisProCacheWriter cacheWriter;

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    private RedisCacheConfiguration defaultConfiguration;
    private MeterRegistry meterRegistry;
    private RedisProCacheManager cacheManager;

    @BeforeEach
    void setUp() {
        defaultConfiguration = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofSeconds(60));
        meterRegistry = new SimpleMeterRegistry();
        cacheManager = new RedisProCacheManager(
                cacheWriter,
                defaultConfiguration,
                ResiCacheFeatures.builder()
                        .meterRegistry(meterRegistry)
                        .operationResolver(new CacheOperationResolver(
                                new DefaultMethodMetadataResolver(), new RedisCacheRegister()))
                        .bloomSupport(mock(BloomSupport.class))
                        .syncSupport(mock(SyncSupport.class))
                        .syncLockTimeout(mock(SyncLockTimeout.class))
                        .build(),   // 生产形状:协作对象在场;无元数据 → 不启用 bloom/sync
                Collections.emptyMap(),
                false);  // transactionAware
    }

    @Nested
    @DisplayName("createRedisCache tests")
    class CreateRedisCacheTests {

        @Test
        @DisplayName("creates RedisProCache with correct parameters")
        void createRedisCache_validName_createsRedisProCache() {
            String cacheName = "test-cache";

            RedisProCache cache = (RedisProCache) cacheManager.createRedisCache(cacheName, null);

            assertThat(cache).isNotNull();
            assertThat(cache.getName()).isEqualTo(cacheName);
        }

        @Test
        @DisplayName("uses provided configuration when specified")
        void createRedisCache_withConfiguration_usesProvidedConfig() {
            String cacheName = "custom-cache";
            RedisCacheConfiguration customConfig = RedisCacheConfiguration.defaultCacheConfig()
                    .entryTtl(Duration.ofSeconds(120));

            RedisProCache cache = (RedisProCache) cacheManager.createRedisCache(cacheName, customConfig);

            // 验证传入的 customConfig 确实被采用(TTL=120s),而非回退默认(60s)
            assertThat(cache).isNotNull();
            assertThat(cache.getCacheConfiguration().getTtlFunction().getTimeToLive(null, null)).isEqualTo(Duration.ofSeconds(120));
        }

        @Test
        @DisplayName("uses default configuration when null provided")
        void createRedisCache_nullConfig_usesDefaultConfig() {
            String cacheName = "default-cache";

            RedisProCache cache = (RedisProCache) cacheManager.createRedisCache(cacheName, null);

            // 验证传 null 时回退到默认配置(TTL=60s,即 defaultConfiguration)
            assertThat(cache).isNotNull();
            assertThat(cache.getCacheConfiguration().getTtlFunction().getTimeToLive(null, null)).isEqualTo(Duration.ofSeconds(60));
        }
    }

    @Test
    @DisplayName("feature construction rejects each missing collaborator before cache creation")
    void features_missingCollaborator_failsAtConstruction() {
        BloomSupport bloom = mock(BloomSupport.class);
        CacheOperationResolver resolver = mock(CacheOperationResolver.class);
        SyncSupport sync = mock(SyncSupport.class);
        SyncLockTimeout timeout = mock(SyncLockTimeout.class);

        assertThatThrownBy(() -> new ResiCacheFeatures(null, null, resolver, sync, timeout))
                .isInstanceOf(NullPointerException.class).hasMessage("bloomSupport");
        assertThatThrownBy(() -> new ResiCacheFeatures(null, bloom, null, sync, timeout))
                .isInstanceOf(NullPointerException.class).hasMessage("operationResolver");
        assertThatThrownBy(() -> new ResiCacheFeatures(null, bloom, resolver, null, timeout))
                .isInstanceOf(NullPointerException.class).hasMessage("syncSupport");
        assertThatThrownBy(() -> new ResiCacheFeatures(null, bloom, resolver, sync, null))
                .isInstanceOf(NullPointerException.class).hasMessage("syncLockTimeout");
        assertThatThrownBy(() -> ResiCacheFeatures.builder().build())
                .isInstanceOf(NullPointerException.class).hasMessage("bloomSupport");
    }

    @Test
    @DisplayName("feature construction normalizes absent metrics and preserves an enabled registry")
    void features_metricsAbsence_usesSharedDisabledRegistry() {
        BloomSupport bloom = mock(BloomSupport.class);
        CacheOperationResolver resolver = mock(CacheOperationResolver.class);
        SyncSupport sync = mock(SyncSupport.class);
        SyncLockTimeout timeout = mock(SyncLockTimeout.class);

        assertThat(new ResiCacheFeatures(null, bloom, resolver, sync, timeout).getMeterRegistry())
                .isSameAs(DisabledMetricsRegistry.INSTANCE);
        assertThat(new ResiCacheFeatures(meterRegistry, bloom, resolver, sync, timeout).getMeterRegistry())
                .isSameAs(meterRegistry);
    }

    @Nested
    @DisplayName("getCache tests")
    class GetCacheTests {

        @Test
        @DisplayName("creates new cache when not found")
        void getCache_nonExistingCache_createsNew() {
            String cacheName = "new-cache";

            var cache = cacheManager.getCache(cacheName);

            assertThat(cache).isInstanceOf(RedisProCache.class);
            assertThat(cache.getName()).isEqualTo(cacheName);
            assertThat(cacheManager.getCache(cacheName)).isSameAs(cache);
        }
    }

    @Nested
    @DisplayName("cache manager behavior tests")
    class ManagerBehaviorTests {

        @Test
        @DisplayName("can create multiple caches with different names")
        void createMultipleCaches_differentNames_allCreated() {
            RedisProCache cache1 = (RedisProCache) cacheManager.createRedisCache("cache-1", null);
            RedisProCache cache2 = (RedisProCache) cacheManager.createRedisCache("cache-2", null);

            assertThat(cache1.getName()).isEqualTo("cache-1");
            assertThat(cache2.getName()).isEqualTo("cache-2");
            assertThat(cache1).isNotEqualTo(cache2);
        }
    }
}
