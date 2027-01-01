package io.github.davidhlp.spring.cache.redis.cache;






import io.github.davidhlp.spring.cache.redis.config.RedisProCacheProperties;
import io.github.davidhlp.spring.cache.redis.protection.breakdown.LockManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * SyncSupport 单元测试
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("SyncSupport Tests")
class SyncSupportTest {

    @Mock
    private LockManager lockManager;

    private RedisProCacheProperties properties;

    @BeforeEach
    void setUp() {
        // 真实 POJO（默认 sync-lock.local-only=false → 空 managers 时 fail-fast）
        properties = new RedisProCacheProperties();
    }

    @Test
    @DisplayName("does not invoke loader when failing fast on missing distributed backend")
    void executeSync_noManagers_failsFast_doesNotInvokeLoader() {
        SyncSupport noManagerSupport = new SyncSupport(new ArrayList<>(), properties);
        AtomicBoolean loaderCalled = new AtomicBoolean(false);

        assertThatThrownBy(() -> noManagerSupport.executeSync("test-key", () -> {
            loaderCalled.set(true);
            return "value";
        }, 5)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sync=true 已声明但无分布式锁后端")
                .hasMessageContaining("local-only=true");

        assertThat(loaderCalled.get()).isFalse();
    }

    @Test
    @DisplayName("degrades to single-JVM sync when no managers but local-only explicitly enabled")
    void executeSync_noManagers_localOnly_degradesToJvm() {
        properties.getSyncLock().setLocalOnly(true);
        SyncSupport noManagerSupport = new SyncSupport(new ArrayList<>(), properties);

        String result = noManagerSupport.executeSync("test-key", () -> "value", 5);

        assertThat(result).isEqualTo("value");
    }

    @Test
    @DisplayName("protectionMode reports the actual sync-protection state for health reporting")
    void protectionMode_tracksBackendAndLocalOnly() {
        properties.getSyncLock().setLocalOnly(true);
        assertThat(new SyncSupport(new ArrayList<>(), properties).protectionMode())
                .isEqualTo(SyncSupport.ProtectionMode.LOCAL_ONLY);

        properties.getSyncLock().setLocalOnly(false);
        assertThat(new SyncSupport(new ArrayList<>(), properties).protectionMode())
                .isEqualTo(SyncSupport.ProtectionMode.FAIL_FAST);

        assertThat(new SyncSupport(new ArrayList<>(List.of(lockManager)), properties).protectionMode())
                .isEqualTo(SyncSupport.ProtectionMode.DISTRIBUTED);
    }

    @Test
    @DisplayName("returns result when lock acquired successfully")
    void executeSync_lockAcquired_returnsResult() throws InterruptedException {
        when(lockManager.tryAcquire(anyString(), anyLong())).thenReturn(Optional.of(mock(LockManager.LockHandle.class)));

        SyncSupport syncSupport = new SyncSupport(new ArrayList<>(List.of(lockManager)), properties);
        String result = syncSupport.executeSync("test-key", () -> "value", 5);

        assertThat(result).isEqualTo("value");
    }

    @Test
    void interruptedAcquisitionPreservesInterruptAndSkipsLoader() throws InterruptedException {
        InterruptedException interruption = new InterruptedException("Thread interrupted");
        when(lockManager.tryAcquire(anyString(), anyLong())).thenThrow(interruption);
        SyncSupport support = new SyncSupport(new ArrayList<>(List.of(lockManager)), properties);
        AtomicBoolean loaderCalled = new AtomicBoolean();
        try {
            assertThatThrownBy(() -> support.executeSync("test-key", () -> {
                loaderCalled.set(true);
                return "value";
            }, 5)).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Thread interrupted while acquiring distributed lock: keyFingerprint=")
                    .hasCause(interruption);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            assertThat(loaderCalled).isFalse();
        } finally {
            Thread.interrupted();
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, 0, 1, Long.MAX_VALUE})
    void passesTimeoutToLockManager(long seconds) throws InterruptedException {
        when(lockManager.tryAcquire(anyString(), anyLong()))
                .thenReturn(Optional.of(mock(LockManager.LockHandle.class)));
        SyncSupport support = new SyncSupport(new ArrayList<>(List.of(lockManager)), properties);

        assertThat(support.executeSync("test-key", () -> "value", seconds)).isEqualTo("value");
        verify(lockManager).tryAcquire("test-key", seconds);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void mixedProtocolsShareLocalQueueButNeverResults(boolean loaderLeader) throws Exception {
        var properties = new RedisProCacheProperties();
        properties.getSyncLock().setLocalOnly(true);
        var support = new SyncSupport(java.util.List.of(), properties);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var secondWork = new java.util.concurrent.CountDownLatch(1);
        java.util.function.Supplier<String> firstWork = () -> {
            entered.countDown();
            try {
                if (!release.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Test gate timed out");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            return "first";
        };
        java.util.function.Supplier<Integer> otherWork = () -> {
            secondWork.countDown();
            return 42;
        };
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> loaderLeader
                    ? support.executeSync("same-key", firstWork, 5)
                    : support.executeSyncChain("same-key", firstWork, 5));
            assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var second = pool.submit(() -> loaderLeader
                    ? support.executeSyncChain("same-key", otherWork, 5)
                    : support.executeSync("same-key", otherWork, 5));
            try {
                assertThat(secondWork.await(200, java.util.concurrent.TimeUnit.MILLISECONDS)).isFalse();
            } finally {
                release.countDown();
            }
            assertThat(first.get(5, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo("first");
            assertThat(second.get(5, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(42);
            assertThat(support.executeSync("same-key", () ->
                    support.executeSyncChain("same-key", () -> "nested", 0), 5)).isEqualTo("nested");
        } finally {
            release.countDown();
        }
    }
}
