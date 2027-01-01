package io.github.davidhlp.spring.cache.redis.cache;

import io.github.davidhlp.spring.cache.redis.chain.CacheOperation;
import io.github.davidhlp.spring.cache.redis.chain.CacheResult;
import io.github.davidhlp.spring.cache.redis.chain.model.CacheContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.redis.connection.RedisClusterConnection;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisKeyCommands;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ActualCacheCleanTest {

    private static final String KEY = "cache::user:1";
    private final RedisConnection connection = mock(RedisConnection.class);
    private final RedisKeyCommands keys = mock(RedisKeyCommands.class);

    @Test
    void literalUsesOnlyOneUnlink() {
        when(keys.unlink(KEY.getBytes())).thenReturn(1L);

        assertThat(clean(connection, KEY).deletedCount()).isOne();

        verify(keys).unlink(KEY.getBytes());
        verify(keys, never()).scan(any(ScanOptions.class));
        verify(keys, never()).del(any(byte[][].class));
    }

    @Test
    void literalFallsBackToDelAndReportsRedisFailureIfBothFail() {
        var denied = new IllegalStateException("DEL denied");
        when(keys.unlink(KEY.getBytes())).thenThrow(new UnsupportedOperationException());
        when(keys.del(KEY.getBytes())).thenReturn(1L).thenThrow(denied);

        assertThat(clean(connection, KEY).deletedCount()).isOne();
        CacheResult failure = clean(connection, KEY);
        assertThat(failure.failureKind()).isEqualTo(CacheResult.FailureKind.REDIS);
        assertThat(failure.cause()).isSameAs(denied);
        verify(keys, never()).scan(any(ScanOptions.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"cache::*", "cache::?", "cache::[ab]", "cache::\\a", "cache::\\"})
    void globOrEscapeKeepsScan(String pattern) {
        assertScanned(connection, pattern);
    }

    @Test
    void clusterAndDeferredRepliesKeepScan() {
        assertScanned(mock(RedisClusterConnection.class), KEY);
        when(connection.isQueueing()).thenReturn(true);
        assertScanned(connection, KEY);
        when(connection.isQueueing()).thenReturn(false);
        when(connection.isPipelined()).thenReturn(true);
        assertScanned(connection, KEY);
    }

    @SuppressWarnings("unchecked")
    private void assertScanned(RedisConnection target, String pattern) {
        Cursor<byte[]> cursor = mock(Cursor.class);
        when(keys.scan(any(ScanOptions.class))).thenReturn(cursor);
        assertThat(clean(target, pattern).isSuccess()).isTrue();
        verify(cursor).close();
        verify(keys, never()).unlink(any(byte[][].class));
    }

    @SuppressWarnings("unchecked")
    private CacheResult clean(RedisConnection target, String pattern) {
        when(target.keyCommands()).thenReturn(keys);
        RedisTemplate<String, Object> template = mock(RedisTemplate.class);
        when(template.execute(any(RedisCallback.class))).thenAnswer(invocation ->
                invocation.getArgument(0, RedisCallback.class).doInRedis(target));
        var handler = new ActualCacheHandler(template, null, null, null, new CacheErrorHandler());
        var context = CacheContext.of(CacheInput.builder().operation(CacheOperation.CLEAN)
                .cacheName("cache").redisKey(pattern).build());
        context.setKeyPattern(pattern);
        return handler.handle(context).result();
    }
}
