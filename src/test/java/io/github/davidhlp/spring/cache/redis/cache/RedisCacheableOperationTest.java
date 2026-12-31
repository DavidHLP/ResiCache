package io.github.davidhlp.spring.cache.redis.cache;




import io.github.davidhlp.spring.cache.redis.protection.refresh.EarlyExpirationMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * RedisCacheableOperation 单元测试
 */
@DisplayName("RedisCacheableOperation Tests")
class RedisCacheableOperationTest {

    @Nested
    @DisplayName("Builder 测试")
    class BuilderTests {

        @Test
        @DisplayName("builder 默认值")
        void builder_defaultValues() {
            RedisCacheableOperation operation = RedisCacheableOperation.builder()
                    .name("test")
                    .build();

            assertThat(operation.isSync()).isFalse();
            assertThat(operation.getSyncTimeout()).isEqualTo(10L);
            assertThat(operation.getTtl()).isEqualTo(0L);
            assertThat(operation.isCacheNullValues()).isFalse();
            assertThat(operation.isUseBloomFilter()).isFalse();
            assertThat(operation.isRandomTtl()).isFalse();
            assertThat(operation.isEnableEarlyExpiration()).isFalse();
        }

        @Test
        @DisplayName("builder 设置所有属性")
        void builder_allProperties() {
            RedisCacheableOperation operation = RedisCacheableOperation.builder()
                    .name("fullOperation")
                    .cacheNames("cache1", "cache2")
                    .key("#key")
                    .unless("#result == null")
                    .sync(true)
                    .syncTimeout(20)
                    .ttl(300)
                    .type(String.class)
                    .cacheNullValues(true)
                    .useBloomFilter(true)
                    .randomTtl(true)
                    .variance(0.2f)
                    .enableEarlyExpiration(true)
                    .earlyExpirationThreshold(0.8)
                    .earlyExpirationMode(EarlyExpirationMode.ASYNC)
                    .build();

            assertThat(operation.getName()).isEqualTo("fullOperation");
            assertThat(operation.getCacheNames()).containsExactly("cache1", "cache2");
            assertThat(operation.getKey()).isEqualTo("#key");
            assertThat(operation.getUnless()).isEqualTo("#result == null");
            assertThat(operation.isSync()).isTrue();
            assertThat(operation.getSyncTimeout()).isEqualTo(20L);
            assertThat(operation.getTtl()).isEqualTo(300L);
            assertThat(operation.getType()).isEqualTo(String.class);
            assertThat(operation.isCacheNullValues()).isTrue();
            assertThat(operation.isUseBloomFilter()).isTrue();
            assertThat(operation.isRandomTtl()).isTrue();
            assertThat(operation.getVariance()).isEqualTo(0.2f);
            assertThat(operation.isEnableEarlyExpiration()).isTrue();
            assertThat(operation.getEarlyExpirationThreshold()).isEqualTo(0.8);
            assertThat(operation.getEarlyExpirationMode()).isEqualTo(EarlyExpirationMode.ASYNC);
        }
    }
}
