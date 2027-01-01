package io.github.davidhlp.spring.cache.redis.cache;




import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * BloomFilterConfig 单元测试
 */
@DisplayName("BloomFilterConfig Tests")
class BloomFilterConfigTest {

    @Nested
    @DisplayName("构造函数")
    class ConstructorTests {

        @Test
        @DisplayName("使用默认值创建配置")
        void constructor_defaultValues() {
            BloomFilterConfig config = new BloomFilterConfig("bf:", 8388608, 3, 10000);

            assertThat(config.getKeyPrefix()).isEqualTo("bf:");
            assertThat(config.getBitSize()).isEqualTo(8388608);
            assertThat(config.getHashFunctions()).isEqualTo(3);
            assertThat(config.getHashCacheSize()).isEqualTo(10000);
        }

        @Test
        @DisplayName("bitSize最小值为1")
        void constructor_bitSizeMinValue() {
            // 传入0，应该被调整为1
            BloomFilterConfig config = new BloomFilterConfig("bf:", 0, 3, 10000);
            assertThat(config.getBitSize()).isEqualTo(1);
        }

        @Test
        @DisplayName("bitSize为负数时最小值为1")
        void constructor_negativeBitSize() {
            BloomFilterConfig config = new BloomFilterConfig("bf:", -100, 3, 10000);
            assertThat(config.getBitSize()).isEqualTo(1);
        }

        @Test
        @DisplayName("hashFunctions最小值为1")
        void constructor_hashFunctionsMinValue() {
            BloomFilterConfig config = new BloomFilterConfig("bf:", 1024, 0, 10000);
            assertThat(config.getHashFunctions()).isEqualTo(1);
        }

        @Test
        @DisplayName("hashFunctions为负数时最小值为1")
        void constructor_negativeHashFunctions() {
            BloomFilterConfig config = new BloomFilterConfig("bf:", 1024, -5, 10000);
            assertThat(config.getHashFunctions()).isEqualTo(1);
        }

        @Test
        @DisplayName("hashCacheSize最小值为1")
        void constructor_hashCacheSizeMinValue() {
            BloomFilterConfig config = new BloomFilterConfig("bf:", 1024, 3, 0);
            assertThat(config.getHashCacheSize()).isEqualTo(1);
        }

        @Test
        @DisplayName("hashCacheSize为负数时最小值为1")
        void constructor_negativeHashCacheSize() {
            BloomFilterConfig config = new BloomFilterConfig("bf:", 1024, 3, -100);
            assertThat(config.getHashCacheSize()).isEqualTo(1);
        }

        @Test
        @DisplayName("Valid custom settings survive normalization")
        void constructor_preservesCustomSettings() {
            BloomFilterConfig config = new BloomFilterConfig("custom:", 4096, 5, 5000);
            assertThat(config.getKeyPrefix()).isEqualTo("custom:");
            assertThat(config.getBitSize()).isEqualTo(4096);
            assertThat(config.getHashFunctions()).isEqualTo(5);
            assertThat(config.getHashCacheSize()).isEqualTo(5000);
        }
    }

    @Test
    @DisplayName("Long.MIN_VALUE 哈希值也映射到有效的位索引")
    void positionFor_minLong_returnsNonNegativeModulo() {
        assertThat(BloomFilterConfig.positionFor(Long.MIN_VALUE, 1000))
                .isEqualTo(192);
    }

}
