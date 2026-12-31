package io.github.davidhlp.spring.cache.redis.cache;





import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.davidhlp.spring.cache.redis.protection.bloom.filter.BloomIFilter;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import java.util.Arrays;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.RedisClusterConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;

/**
 * 基于Redis的布隆过滤器实现。
 *
 * <p>Each add or check uses one raw hash command, independent of the cache value serializer.
 * <p>异常处理：所有异常都会被记录并通过 Micrometer 指标监控。
 */
@Slf4j
class RedisBloomIFilter implements BloomIFilter {

    private final RedisTemplate<String, ?> redisTemplate;
    private final BloomFilterConfig config;
    private final MeterRegistry meterRegistry;

    private Cache<String, int[]> hashPositionCache;
    private Counter checkFailureCounter;
    private Counter addFailureCounter;

    @Autowired
    public RedisBloomIFilter(
            RedisTemplate<String, ?> redisTemplate,
            BloomFilterConfig config,
            @Autowired(required = false) MeterRegistry meterRegistry) {
        this.redisTemplate = redisTemplate;
        this.config = config;
        this.meterRegistry = meterRegistry;
    }

    @PostConstruct
    public void init() {
        this.hashPositionCache = Caffeine.newBuilder()
                .maximumSize(config.getHashCacheSize())
                .build();
        this.checkFailureCounter = MetricsWriter.counter(
                meterRegistry, "bloomsift.check.failures", "Number of bloom filter check failures");
        this.addFailureCounter = MetricsWriter.counter(
                meterRegistry, "bloomsift.add.failures", "Number of bloom filter add failures");
    }

    @Override
    public void add(String cacheName, String key) {
        if (cacheName == null || key == null) {
            return;
        }

        String bloomKey = bloomKey(cacheName);
        try {
            int[] positions = hashPositionCache.get(key, config::positionsFor);

            // Spring Data exposes only single-field hSet. Repeated positions write the same marker.
            byte[][] args = new byte[1 + 2 * positions.length][];
            args[0] = bloomKey.getBytes();
            byte[] marker = "1".getBytes();
            for (int i = 0; i < positions.length; i++) {
                args[2 * i + 1] = Integer.toString(positions[i]).getBytes();
                args[2 * i + 2] = marker;
            }
            Object reply = redisTemplate.execute((RedisCallback<Object>) connection ->
                    connection instanceof RedisClusterConnection cluster
                            ? cluster.execute("HSET", args[0], Arrays.asList(args).subList(1, args.length))
                            : connection.execute("HSET", args));
            // Zero (or false) is valid when Redis overwrites existing fields.
            if (reply == null) {
                throw new IllegalStateException("Missing Bloom HSET reply");
            }
            log.debug("Bloom filter add: cacheName={}", cacheName);
        } catch (Exception e) {
            FailureReport.error(log, "Bloom filter add failed", cacheName, null, e);
            if (addFailureCounter != null) {
                MetricsWriter.increment(addFailureCounter);
            }
        }
    }

    @Override
    public boolean mightContain(String cacheName, String key) {
        if (cacheName == null || key == null) {
            return false;
        }

        String bloomKey = bloomKey(cacheName);
        try {
            int[] positions = hashPositionCache.get(key, config::positionsFor);

            byte[][] fields = new byte[positions.length][];
            for (int i = 0; i < positions.length; i++) {
                fields[i] = Integer.toString(positions[i]).getBytes();
            }
            List<byte[]> values = redisTemplate.execute((RedisCallback<List<byte[]>>) connection ->
                    connection.hashCommands().hMGet(bloomKey.getBytes(), fields));
            if (values == null || values.size() != fields.length) {
                throw new IllegalStateException("Invalid Bloom HMGET reply");
            }
            for (byte[] value : values) {
                if (value == null) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            FailureReport.error(log, "Bloom filter check failed", cacheName, null, e);
            if (checkFailureCounter != null) {
                MetricsWriter.increment(checkFailureCounter);
            }
            // 异常时默认返回 true，避免误拒绝（安全侧）
            return true;
        }
    }

    @Override
    public void clear(String cacheName) {
        if (cacheName == null) {
            return;
        }

        String bloomKey = bloomKey(cacheName);
        try {
            redisTemplate.delete(bloomKey);
            log.debug("Bloom filter deleted: cacheName={}", cacheName);
        } catch (Exception e) {
            FailureReport.error(log, "Bloom filter delete failed", cacheName, null, e);
        }
    }

    private String bloomKey(String cacheName) {
        return config.getKeyPrefix() + cacheName;
    }


}
