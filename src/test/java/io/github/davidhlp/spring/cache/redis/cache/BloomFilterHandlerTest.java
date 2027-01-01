package io.github.davidhlp.spring.cache.redis.cache;




import io.github.davidhlp.spring.cache.redis.chain.CacheOperation;
import io.github.davidhlp.spring.cache.redis.chain.CacheResult;
import io.github.davidhlp.spring.cache.redis.chain.HandlerResult;
import io.github.davidhlp.spring.cache.redis.chain.model.CacheContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BloomFilterHandler 单元测试 — marker-free 语义。
 *
 * <p>锁定契约:
 * <ul>
 *   <li>GET:布隆判定确定 miss → 短路 miss + 计一次语义 counter;判定允许 → 继续链</li>
 *   <li>PUT / PUT_IF_ABSENT:仅在成功且非 skip 时回填 {@link BloomSupport#add}</li>
 *   <li>CLEAN:不触碰 Bloom(不 add、不 clear、无 rebuilding marker)</li>
 *   <li>{@link BloomSupport} 统一承担读侧判定与 add/clear</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("BloomFilterHandler Tests")
class BloomFilterHandlerTest {

    private static final String CACHE_NAME = "test-cache";
    private static final String KEY = "test:key";
    private static final String ACTUAL_KEY = "key";

    @Mock
    private BloomSupport bloomSupport;


    @Mock
    private RedisCacheableOperation cacheOperation;

    private BloomFilterHandler handler;

    @BeforeEach
    void setUp() {
        handler = new BloomFilterHandler(bloomSupport);
    }

    private CacheContext createContext(CacheOperation operation) {
        CacheInput input = new CacheInput(
                operation,
                CACHE_NAME,
                KEY,
                ACTUAL_KEY,
                new byte[]{1},
                "value",
                null,
                cacheOperation);
        return new CacheContext(input);
    }

    @Nested
    @DisplayName("shouldHandle")
    class ShouldHandleTests {

        @Test
        @DisplayName("returns true when cacheOperation.useBloomFilter is true")
        void shouldHandle_bloomFilterEnabled_returnsTrue() {
            when(cacheOperation.isUseBloomFilter()).thenReturn(true);
            CacheContext context = createContext(CacheOperation.GET);

            boolean result = handler.shouldHandle(context);

            assertThat(result).isTrue();
        }

        @Test
        @DisplayName("returns false when cacheOperation.useBloomFilter is false")
        void shouldHandle_bloomFilterDisabled_returnsFalse() {
            when(cacheOperation.isUseBloomFilter()).thenReturn(false);
            CacheContext context = createContext(CacheOperation.GET);

            boolean result = handler.shouldHandle(context);

            assertThat(result).isFalse();
        }

        @Test
        @DisplayName("returns false when cacheOperation is null")
        void shouldHandle_nullCacheOperation_returnsFalse() {
            CacheInput input = new CacheInput(
                    CacheOperation.GET,
                    CACHE_NAME,
                    KEY,
                    ACTUAL_KEY,
                    new byte[]{1},
                    "value",
                    null,
                    null);
            CacheContext context = new CacheContext(input);

            boolean result = handler.shouldHandle(context);

            assertThat(result).isFalse();
        }
    }

    @Nested
    @DisplayName("doHandle - GET operation")
    class GetOperationTests {

        @Test
        @DisplayName("returns miss and terminates when bloom filter rejects key")
        void handleGet_bloomRejects_returnsMissAndTerminates() {
            when(bloomSupport.definiteMiss(CACHE_NAME, ACTUAL_KEY)).thenReturn(true);
            CacheContext context = createContext(CacheOperation.GET);

            HandlerResult result = handler.doHandle(context, CacheResult::success);

            assertThat(result.shouldTerminate()).isTrue();
            assertThat(result.result()).isEqualTo(CacheResult.miss());
        }

        @Test
        @DisplayName("continues chain when bloom filter allows key")
        void handleGet_bloomAllows_returnsContinueChain() {
            when(bloomSupport.definiteMiss(CACHE_NAME, ACTUAL_KEY)).thenReturn(false);
            CacheContext context = createContext(CacheOperation.GET);

            HandlerResult result = handler.doHandle(context, CacheResult::success);

            assertThat(result.shouldTerminate()).isFalse();
            verify(bloomSupport).definiteMiss(CACHE_NAME, ACTUAL_KEY);
        }
    }

    @Nested
    @DisplayName("doHandle - write operations")
    class WriteOperationTests {

        @Test
        @DisplayName("PUT continues chain (post-process deferred to afterChainExecution)")
        void handlePut_continuesChain() {
            CacheContext context = createContext(CacheOperation.PUT);

            HandlerResult result = handler.doHandle(context, CacheResult::success);

            assertThat(result.shouldTerminate()).isFalse();
        }

        @Test
        @DisplayName("PUT_IF_ABSENT continues chain (post-process deferred to afterChainExecution)")
        void handlePutIfAbsent_continuesChain() {
            CacheContext context = createContext(CacheOperation.PUT_IF_ABSENT);

            HandlerResult result = handler.doHandle(context, CacheResult::success);

            assertThat(result.shouldTerminate()).isFalse();
        }

        @Test
        @DisplayName("CLEAN continues chain without touching bloom")
        void handleClean_continuesChain() {
            CacheContext context = createContext(CacheOperation.CLEAN);

            HandlerResult result = handler.doHandle(context, CacheResult::success);

            assertThat(result.shouldTerminate()).isFalse();
            verify(bloomSupport, never()).definiteMiss(anyString(), anyString());
            verify(bloomSupport, never()).clear(anyString());
        }
    }

    @Nested
    @DisplayName("requiresPostProcess")
    class RequiresPostProcessTests {

        @Test
        @DisplayName("returns true for PUT")
        void requiresPostProcess_put_returnsTrue() {
            CacheContext context = createContext(CacheOperation.PUT);

            assertThat(handler.requiresPostProcess(context)).isTrue();
        }

        @Test
        @DisplayName("returns true for PUT_IF_ABSENT")
        void requiresPostProcess_putIfAbsent_returnsTrue() {
            CacheContext context = createContext(CacheOperation.PUT_IF_ABSENT);

            assertThat(handler.requiresPostProcess(context)).isTrue();
        }

        @Test
        @DisplayName("returns false for GET (no post-process needed)")
        void requiresPostProcess_getOperation_returnsFalse() {
            CacheContext context = createContext(CacheOperation.GET);

            boolean result = handler.requiresPostProcess(context);

            assertThat(result).isFalse();
            handler.afterChainExecution(context, CacheResult.miss());
            verify(bloomSupport, never()).add(anyString(), anyString());
        }

        @Test
        @DisplayName("returns false for CLEAN because eviction does not touch Bloom")
        void requiresPostProcess_cleanOperation_returnsFalse() {
            CacheContext context = createContext(CacheOperation.CLEAN);

            assertThat(handler.requiresPostProcess(context)).isFalse();
        }
    }

    @Nested
    @DisplayName("afterChainExecution")
    class AfterChainExecutionTests {

        @Test
        @DisplayName("adds key to bloom filter on PUT success")
        void afterChainExecution_putSuccess_addsToBloomFilter() {
            CacheContext context = createContext(CacheOperation.PUT);

            handler.afterChainExecution(context, CacheResult.success());

            verify(bloomSupport).add(CACHE_NAME, ACTUAL_KEY);
        }

        @Test
        @DisplayName("adds key to bloom filter on PUT_IF_ABSENT success")
        void afterChainExecution_putIfAbsentSuccess_addsToBloomFilter() {
            CacheContext context = createContext(CacheOperation.PUT_IF_ABSENT);

            handler.afterChainExecution(context, CacheResult.success());

            verify(bloomSupport).add(CACHE_NAME, ACTUAL_KEY);
        }

        @Test
        @DisplayName("does not touch Bloom on CLEAN success (marker-free: no clear, no marker I/O)")
        void afterChainExecution_cleanSuccess_doesNotTouchBloom() {
            CacheContext context = createContext(CacheOperation.CLEAN);

            handler.afterChainExecution(context, CacheResult.success());

            verify(bloomSupport, never()).add(anyString(), anyString());
            verify(bloomSupport, never()).clear(anyString());
        }

        @Test
        @DisplayName("does nothing when result is not success")
        void afterChainExecution_notSuccess_doesNothing() {
            CacheContext context = createContext(CacheOperation.PUT);

            handler.afterChainExecution(context,
                    CacheResult.failure(CacheOperation.PUT, CacheResult.FailureKind.REDIS,
                            new IllegalStateException("down")));

            verify(bloomSupport, never()).add(anyString(), anyString());
            verify(bloomSupport, never()).clear(anyString());
        }

        @Test
        @DisplayName("does nothing when context is skip remaining")
        void afterChainExecution_skipRemaining_doesNothing() {
            CacheContext context = createContext(CacheOperation.PUT);
            context.markSkipRemaining();

            handler.afterChainExecution(context, CacheResult.success());

            verify(bloomSupport, never()).add(anyString(), anyString());
        }

        @Test
        @DisplayName("skips processing when context is null")
        void afterChainExecution_nullContext_doesNothing() {
            handler.afterChainExecution(null, CacheResult.success());
            // Should not throw
        }

        @Test
        @DisplayName("skips processing when result is null")
        void afterChainExecution_nullResult_doesNothing() {
            handler.afterChainExecution(createContext(CacheOperation.PUT), null);
            // Should not throw
        }
    }
}
