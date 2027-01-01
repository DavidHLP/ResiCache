package io.github.davidhlp.spring.cache.redis.config;




import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * 配置绑定期校验测试(P1-CONFIG-001)。
 *
 * <p>用 {@link ApplicationContextRunner} + {@link EnableConfigurationProperties}
 * 走 Spring Boot 真实绑定路径:非法配置在<b>绑定完成时</b>上下文启动失败
 * (ConfigurationPropertiesBindingPostProcessor 施加 @Validated 校验),
 * 失败信息含完整属性路径;默认配置启动通过。
 */
@DisplayName("Config Binding Validation Tests")
class RedisProCacheBindingValidationTest {

    @Configuration
    @EnableConfigurationProperties(RedisProCacheProperties.class)
    static class PropsConfig {
    }

    private static ApplicationContextRunner runner(String... props) {
        return new ApplicationContextRunner()
                .withUserConfiguration(PropsConfig.class)
                .withPropertyValues(props);
    }

    /** 拼接 startup failure 全 cause 链消息,供路径断言。 */
    private static String fullFailureMessage(org.springframework.boot.test.context.assertj.AssertableApplicationContext ctx) {
        StringBuilder sb = new StringBuilder();
        Throwable t = ctx.getStartupFailure();
        while (t != null) {
            sb.append(t.getMessage()).append('\n');
            t = t.getCause();
        }
        return sb.toString();
    }

    @Nested
    @DisplayName("默认配置通过")
    class DefaultsBootTests {

        @Test
        @DisplayName("默认属性启动通过(无 violation)")
        void defaults_bootClean() {
            runner().run(context -> {
                assertThat(context).hasNotFailed();
                var properties = context.getBean(RedisProCacheProperties.class);
                assertThat(properties.getDefaultTtl()).isEqualTo(Duration.ofMinutes(30));
                var refresh = properties.getEarlyExpiration();
                assertThat(refresh.getPoolSize()).isEqualTo(2);
                assertThat(refresh.getMaxPoolSize()).isEqualTo(10);
                assertThat(refresh.getQueueCapacity()).isEqualTo(100);
                assertThat(properties.getSyncLock().getTimeout()).isEqualTo(3000L);
                assertThat(properties.getSyncLock().getUnit()).isEqualTo(TimeUnit.MILLISECONDS);
                var redisson = properties.getRedisson();
                assertThat(redisson.getConnectionPoolSize()).isEqualTo(64);
                assertThat(redisson.getConnectionMinimumIdleSize()).isEqualTo(10);
                assertThat(redisson.getIdleConnectionTimeout()).isEqualTo(10000);
                assertThat(redisson.getConnectTimeout()).isEqualTo(10000);
                assertThat(redisson.getTimeout()).isEqualTo(3000);
                assertThat(redisson.getRetryAttempts()).isEqualTo(3);
                assertThat(redisson.getRetryInterval()).isEqualTo(1500);
            });
        }

        @Test
        @DisplayName("显式合法值(bloom/redisson 边界)启动通过")
        void explicitValidValues_bootClean() {
            runner(
                    "resi-cache.bloom.bit-size=1024",
                    "resi-cache.bloom.hash-functions=5",
                    "resi-cache.redis.mode=single",
                    "resi-cache.redis.port=6380",
                    "resi-cache.default-ttl=1h",
                    "resi-cache.disabled-handlers[0]=early-expiration",
                    "resi-cache.early-expiration.pool-size=4",
                    "resi-cache.early-expiration.max-pool-size=20",
                    "resi-cache.early-expiration.queue-capacity=200",
                    "resi-cache.sync-lock.timeout=5",
                    "resi-cache.sync-lock.unit=seconds",
                    "resi-cache.redisson.connection-pool-size=128")
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        var properties = context.getBean(RedisProCacheProperties.class);
                        assertThat(properties.getDefaultTtl()).isEqualTo(Duration.ofHours(1));
                        assertThat(properties.getDisabledHandlers()).containsExactly("early-expiration");
                        var refresh = properties.getEarlyExpiration();
                        assertThat(refresh.getPoolSize()).isEqualTo(4);
                        assertThat(refresh.getMaxPoolSize()).isEqualTo(20);
                        assertThat(refresh.getQueueCapacity()).isEqualTo(200);
                        assertThat(properties.getSyncLock().getTimeout()).isEqualTo(5L);
                        assertThat(properties.getSyncLock().getUnit()).isEqualTo(TimeUnit.SECONDS);
                        assertThat(properties.getRedisson().getConnectionPoolSize()).isEqualTo(128);
                    });
        }

        @Test
        @DisplayName("redis.mode 两端空白在绑定时被移除")
        void paddedClusterMode_bindsTrimmedValue() {
            runner(
                    "resi-cache.redis.mode= cluster ",
                    "resi-cache.redis.cluster-nodes[0]=node1:6379")
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        assertThat(context.getBean(RedisProCacheProperties.class)
                                        .getRedis().getMode())
                                .isEqualTo("cluster");
                    });
        }

        @Test
        @DisplayName("带空白的 single/sentinel mode 在绑定时被移除")
        void paddedSingleAndSentinelModes_bindTrimmedValues() {
            runner("resi-cache.redis.mode= single ")
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        assertThat(context.getBean(RedisProCacheProperties.class)
                                        .getRedis().getMode())
                                .isEqualTo("single");
                    });
            runner(
                    "resi-cache.redis.mode= sentinel ",
                    "resi-cache.redis.sentinel-master=mymaster",
                    "resi-cache.redis.sentinel-nodes[0]=sentinel1:26379")
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        assertThat(context.getBean(RedisProCacheProperties.class)
                                        .getRedis().getMode())
                                .isEqualTo("sentinel");
                    });
        }

        @Test
        @DisplayName("Cluster/SENTINEL 大小写变体在绑定时被拒绝")
        void caseVariantModes_failValidation() {
            runner(
                    "resi-cache.redis.mode=Cluster",
                    "resi-cache.redis.cluster-nodes[0]=node1:6379")
                    .run(context -> {
                        assertThat(context).hasFailed();
                        assertThat(fullFailureMessage(context)).contains("redis.mode");
                    });
            runner(
                    "resi-cache.redis.mode=SENTINEL",
                    "resi-cache.redis.sentinel-master=mymaster",
                    "resi-cache.redis.sentinel-nodes[0]=sentinel1:26379")
                    .run(context -> {
                        assertThat(context).hasFailed();
                        assertThat(fullFailureMessage(context)).contains("redis.mode");
                    });
        }
    }

    @Nested
    @DisplayName("字段约束违规 → 绑定期启动失败(含属性路径)")
    class FieldConstraintTests {

        @Test
        @DisplayName("bloom.bit-size=0 → 失败,消息含 bitSize 路径")
        void bloomBitSize_zero_failsWithPropertyPath() {
            runner("resi-cache.bloom.bit-size=0").run(context -> {
                assertThat(context).hasFailed();
                assertThat(fullFailureMessage(context))
                        .contains("bitSize");
            });
        }

        @Test
        @DisplayName("bloom.hash-functions=0 → 失败")
        void bloomHashFunctions_zero_fails() {
            runner("resi-cache.bloom.hash-functions=0").run(context -> {
                assertThat(context).hasFailed();
            });
        }

        @Test
        @DisplayName("redisson.connection-pool-size=0 → 失败,消息含 connectionPoolSize")
        void redissonPoolSize_zero_fails() {
            runner("resi-cache.redisson.connection-pool-size=0").run(context -> {
                assertThat(context).hasFailed();
                assertThat(fullFailureMessage(context))
                        .contains("connectionPoolSize");
            });
        }

        @Test
        @DisplayName("early-expiration.pool-size=0 → 失败")
        void earlyExpirationPoolSize_zero_fails() {
            runner("resi-cache.early-expiration.pool-size=0").run(context -> {
                assertThat(context).hasFailed();
            });
        }

        @Test
        @DisplayName("redis.port=70000 → 失败(超出 1-65535)")
        void redisPort_outOfRange_fails() {
            runner("resi-cache.redis.port=70000").run(context -> {
                assertThat(context).hasFailed();
                assertThat(fullFailureMessage(context))
                        .contains("port");
            });
        }
    }

    @Nested
    @DisplayName("跨字段约束违规 → 绑定期启动失败(含属性路径)")
    class CrossFieldConstraintTests {

        @Test
        @DisplayName("redis.mode=cluster 但无 cluster-nodes → 失败,消息含 clusterNodes")
        void clusterMode_withoutNodes_fails() {
            runner("resi-cache.redis.mode=cluster").run(context -> {
                assertThat(context).hasFailed();
                assertThat(fullFailureMessage(context))
                        .contains("clusterNodes");
            });
        }

        @Test
        @DisplayName("redis.mode=sentinel 但无 sentinel-master → 失败,消息含 sentinelMaster")
        void sentinelMode_withoutConfig_fails() {
            runner("resi-cache.redis.mode=sentinel").run(context -> {
                assertThat(context).hasFailed();
                assertThat(fullFailureMessage(context))
                        .contains("sentinelMaster");
            });
        }

        @Test
        @DisplayName("redis.mode=未知值 → 失败,消息含 mode")
        void unknownMode_fails() {
            runner("resi-cache.redis.mode=bogus").run(context -> {
                assertThat(context).hasFailed();
                assertThat(fullFailureMessage(context))
                        .contains("mode");
            });
        }

        @Test
        @DisplayName("tls-required=true 但 tls-enabled=false → 失败,消息含 tlsEnabled")
        void tlsRequired_withoutEnabled_fails() {
            runner(
                    "resi-cache.redis.tls-required=true",
                    "resi-cache.redis.tls-enabled=false").run(context -> {
                assertThat(context).hasFailed();
                assertThat(fullFailureMessage(context))
                        .contains("tlsEnabled");
            });
        }
    }
}
