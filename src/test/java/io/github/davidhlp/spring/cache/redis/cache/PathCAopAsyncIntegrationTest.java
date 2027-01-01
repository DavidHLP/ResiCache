package io.github.davidhlp.spring.cache.redis.cache;





import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * async 路径行为 + MDC 透传验证.
 *
 * <p>本 IT 验证 async 路径关键契约:
 * <ol>
 *   <li>{@code retrieve()} 返回 {@code CompletableFuture<byte[]>},异步线程内能
 *       读到正确的缓存值(链处理器 + Redis 操作均工作)</li>
 *   <li>MDC(traceId/spanId)在 writer worker 异步线程内可读(set 在调用线程,
 *       async 线程内仍可见)</li>
 * </ol>
 */
@SpringBootTest(classes = TestApplication.class)
@ActiveProfiles("integration-test")
@Import({TestRedisConfiguration.class, PathCAopAsyncIntegrationTest.WorkerConfiguration.class})
@DisplayName("async 路径 + MDC 透传契约")
class PathCAopAsyncIntegrationTest extends AbstractRedisIntegrationTest {

    private static final String CACHE_NAME = "testCache";
    private static final String KEY = CACHE_NAME + "::async-test-key";
    private static final String EXPECTED_VALUE = "async-test-value";

    @Autowired
    private RedisProCacheWriter redisProCacheWriter;

    @Autowired
    private CacheValueCodec valueCodec;

    @Autowired
    private RedisTemplate<String, Object> redisCacheTemplate;

    @Autowired
    private WorkerFixture fixture;

    @Autowired
    private WorkerEvidence evidence;

    @Test
    void supportedAopMethodCarriesPolicyAndMdcIntoRealWriterWorkers() {
        evidence.observations.clear();
        MDC.put("traceId", "real-worker-trace");
        try {
            assertThat(org.springframework.aop.support.AopUtils.isAopProxy(fixture)).isTrue();
            assertThat(fixture.load()).isEqualTo("loaded");
            assertThat(evidence.observations).hasSize(2).allSatisfy(observation -> {
                assertThat(observation.virtual()).isTrue();
                assertThat(observation.trace()).isEqualTo("real-worker-trace");
                assertThat(observation.ttl()).isEqualTo(123L);
                assertThat(observation.cacheNull()).isTrue();
                assertThat(observation.method()).isEqualTo("load");
            });
            assertThat(redisCacheTemplate.getExpire("testCache::worker", TimeUnit.SECONDS)).isBetween(115L, 123L);
            assertThat(MDC.get("traceId")).isEqualTo("real-worker-trace");
        } finally {
            MDC.clear();
        }
    }

    record Observation(boolean virtual, String trace, long ttl, boolean cacheNull, String method) { }

    static class WorkerEvidence implements io.github.davidhlp.spring.cache.redis.chain.observer.ChainObserver {
        final java.util.List<Observation> observations = new java.util.concurrent.CopyOnWriteArrayList<>();
        private final MethodMetadataResolver resolver;

        WorkerEvidence(MethodMetadataResolver resolver) {
            this.resolver = resolver;
        }

        @Override
        public Object onChainStart(io.github.davidhlp.spring.cache.redis.chain.model.CacheContext context) {
            if ("testCache::worker".equals(context.getRedisKey())) {
                observations.add(new Observation(Thread.currentThread().isVirtual(), MDC.get("traceId"),
                        context.policy().ttl(), context.policy().cacheNullValues(),
                        resolver.currentMethod() == null ? null : resolver.currentMethod().getName()));
            }
            return null;
        }
    }

    static class WorkerFixture {
        private final RedisProCacheWriter writer;
        private final RedisTemplate<String, Object> template;

        WorkerFixture(RedisProCacheWriter writer, RedisTemplate<String, Object> template) {
            this.writer = writer;
            this.template = template;
        }

        @io.github.davidhlp.spring.cache.redis.annotation.RedisCacheable(
                cacheNames = "testCache", key = "'entry'", ttl = 123, cacheNullValues = true)
        public String load() {
            byte[] key = "testCache::worker".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            @SuppressWarnings("unchecked")
            org.springframework.data.redis.serializer.RedisSerializer<Object> serializer =
                    (org.springframework.data.redis.serializer.RedisSerializer<Object>) template.getValueSerializer();
            writer.store("testCache", key, serializer.serialize("worker-value"), java.time.Duration.ofSeconds(20)).join();
            assertThat(writer.retrieve("testCache", key).join()).isNotNull();
            return "loaded";
        }
    }

    @org.springframework.boot.test.context.TestConfiguration
    static class WorkerConfiguration {
        @org.springframework.context.annotation.Bean
        WorkerFixture workerFixture(RedisProCacheWriter writer,
                @org.springframework.beans.factory.annotation.Qualifier("redisCacheTemplate") RedisTemplate<String, Object> template) {
            return new WorkerFixture(writer, template);
        }

        @org.springframework.context.annotation.Bean
        WorkerEvidence workerEvidence(MethodMetadataResolver resolver) {
            return new WorkerEvidence(resolver);
        }
    }

    @BeforeEach
    void setUp() {
        redisCacheTemplate.getConnectionFactory().getConnection().flushDb();
    }

    @Test
    @DisplayName("Async retrieval preserves the caller trace ID")
    void mdcPropagatesAcrossAsyncBoundary() throws Exception {
        redisCacheTemplate.opsForValue().set(KEY, CachedValue.of(EXPECTED_VALUE, 60));
        String traceId = "trace-" + System.nanoTime();
        MDC.put("traceId", traceId);

        try {
            CompletableFuture<byte[]> future =
                    redisProCacheWriter.retrieve(CACHE_NAME, KEY.getBytes(StandardCharsets.UTF_8));

            assertThat(valueCodec.fromValueBytes(future.get(5, TimeUnit.SECONDS))).isEqualTo(EXPECTED_VALUE);

            // 调用线程上的 MDC 不应被 async 路径污染(async 路径只 set+clear 自己线程,
            // 不影响调用线程)
            assertThat(MDC.get("traceId"))
                    .as("调用线程上的 MDC 不应被 async 路径清掉(每个 async 线程独立 clear)")
                    .isEqualTo(traceId);
        } finally {
            MDC.clear();
        }
    }
}
